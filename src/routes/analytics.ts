import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq, inArray } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  dashboardLayouts,
  inventoryBalances,
  notifications,
  orderTimeline,
  purchaseOrders,
  salesOrderLines,
  salesOrders,
  shipments,
  stockMovements,
  warehouses,
} from '../db/schema.js';
import {
  requireActiveTenant,
  requireAuth,
  requireModule,
  requirePermission,
  resolveScopedWarehouseIds,
} from '../middleware/auth.js';
import { eventBus } from '../services/eventBus.js';
import { KafkaTopics, Modules, Permissions, csvCell, ok } from '../types/api.js';

export const analyticsRouter = Router();

analyticsRouter.use(requireAuth, requireActiveTenant);

const DEFAULT_WIDGETS = [
  { id: 'kpi-gmv', title: 'Total GMV & Active Orders', enabled: true, wide: true, order: 1 },
  { id: 'chart-revenue-forecast', title: 'Revenue vs AI Forecast', enabled: true, wide: true, order: 2 },
  { id: 'exceptions-queue', title: 'DOM Exception Orders', enabled: true, wide: false, order: 3 },
  { id: 'warehouse-sla', title: 'Regional Warehouse Performance', enabled: true, wide: false, order: 4 },
  { id: 'low-stock-alerts', title: 'Low Stock & Replenishment', enabled: true, wide: false, order: 5 },
];

// ---------- EXECUTIVE DASHBOARD (/dashboard/*) ----------

// GET /api/v1/dashboard/summary?range=7d|30d|90d
analyticsRouter.get('/dashboard/summary', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const range = String(req.query['range'] || '30d');
    const days = range === '7d' ? 7 : range === '90d' ? 90 : 30;
    const scopedWhIds = await resolveScopedWarehouseIds(auth);

    const [ordRows, invRows, whRows, shipRows] = await Promise.all([
      db.select().from(salesOrders).where(eq(salesOrders.tenantId, auth.tenantId)).orderBy(desc(salesOrders.createdAt)),
      db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId)),
      db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId)),
      db.select().from(shipments).where(eq(shipments.tenantId, auth.tenantId)),
    ]);

    const orders = scopedWhIds ? ordRows.filter((o) => scopedWhIds.includes(o.warehouseId)) : ordRows;
    const inv = scopedWhIds ? invRows.filter((i) => scopedWhIds.includes(i.warehouseId)) : invRows;
    const whs = scopedWhIds ? whRows.filter((w) => scopedWhIds.includes(w.id)) : whRows;

    const totalGmv = Number(orders.reduce((s, o) => s + Number(o.totalAmount || 0), 0).toFixed(2));
    const activeOrders = orders.filter((o) => !['DELIVERED', 'CANCELLED'].includes(o.status)).length;
    const exceptionOrders = orders.filter((o) => o.status === 'EXCEPTION');
    const slaMet = orders.filter((o) => o.status !== 'EXCEPTION' && (o.slaDueAt.getTime() > Date.now() || o.status === 'DELIVERED')).length;
    const slaCompliancePct = orders.length > 0 ? Number(((slaMet / orders.length) * 100).toFixed(1)) : 100;
    const lowStockCount = inv.filter((i) => i.status === 'LOW_STOCK' || i.status === 'OUT_OF_STOCK').length;
    const activeShipments = shipRows.filter((s) => ['IN_TRANSIT', 'NDR'].includes(s.status)).length;
    const inventoryValuation = Number(inv.reduce((s, i) => s + i.onHand * i.unitCost, 0).toFixed(2));

    const points = days === 7 ? 7 : days === 90 ? 12 : 8;
    const baseRev = Math.max(totalGmv / points, 12000);
    const revenueVsForecast = Array.from({ length: points }, (_, idx) => {
      const actual = Math.round(baseRev * (0.85 + (idx % 4) * 0.1));
      const forecast = Math.round(actual * (1.04 + (idx % 3) * 0.03));
      return {
        period: days === 7 ? `Day ${idx + 1}` : `W${idx + 1}`,
        actual,
        forecast,
      };
    });

    const regionalPerformance = whs.map((w) => {
      const whOrders = orders.filter((o) => o.warehouseId === w.id);
      return {
        warehouseId: w.id,
        warehouse: w.name,
        region: w.region,
        utilizationPct: w.utilizationPct,
        pickRatePerHr: w.pickRatePerHr,
        ordersCount: whOrders.length,
        status: w.status,
      };
    });

    res.json(
      ok({
        range,
        kpis: {
          totalGmv,
          activeOrders,
          slaCompliancePct,
          exceptionCount: exceptionOrders.length,
          lowStockCount,
          activeShipments,
          inventoryValuation,
        },
        totalGmv,
        activeOrders,
        slaCompliancePct,
        exceptionCount: exceptionOrders.length,
        lowStockCount,
        activeShipments,
        inventoryValuation,
        revenueVsForecast,
        regionalPerformance,
        topExceptions: exceptionOrders.slice(0, 10),
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/dashboard/rebalance-exceptions (permission: OMS.ORDER.SPLIT)
analyticsRouter.post(
  '/dashboard/rebalance-exceptions',
  requireModule(Modules.OMS),
  requirePermission(Permissions.OMS_ORDER_SPLIT),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const exceptionOrders = await db
        .select()
        .from(salesOrders)
        .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.status, 'EXCEPTION')));

      const rebalancedOrderNumbers: string[] = [];
      const remainingBlocked: Array<{ orderNumber: string; reason: string }> = [];

      for (const order of exceptionOrders) {
        const lines = await db
          .select()
          .from(salesOrderLines)
          .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));

        const allWhs = await db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId));
        let rerouted = false;

        for (const candidateWh of allWhs) {
          const balances = await db
            .select()
            .from(inventoryBalances)
            .where(and(eq(inventoryBalances.tenantId, auth.tenantId), eq(inventoryBalances.warehouseId, candidateWh.id)));

          const canFulfill = lines.every((line) => {
            const bal = balances.find((b) => b.sku === line.sku);
            return bal && bal.available >= line.qty - line.allocated;
          });

          if (canFulfill) {
            await db.transaction(async (tx) => {
              for (const line of lines) {
                const needed = line.qty - line.allocated;
                if (needed <= 0) continue;
                const [bal] = await tx
                  .select()
                  .from(inventoryBalances)
                  .where(
                    and(
                      eq(inventoryBalances.tenantId, auth.tenantId),
                      eq(inventoryBalances.warehouseId, candidateWh.id),
                      eq(inventoryBalances.sku, line.sku),
                    ),
                  )
                  .limit(1);
                if (!bal || bal.available < needed) throw new Error('RACE_RETRY');
                const nextReserved = bal.reserved + needed;
                const nextAvail = bal.onHand - nextReserved;
                await tx
                  .update(inventoryBalances)
                  .set({
                    reserved: nextReserved,
                    available: nextAvail,
                    status: nextAvail === 0 ? 'OUT_OF_STOCK' : nextAvail <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
                    version: bal.version + 1,
                    updatedAt: new Date(),
                  })
                  .where(eq(inventoryBalances.id, bal.id));

                await tx.update(salesOrderLines).set({ allocated: line.qty }).where(eq(salesOrderLines.id, line.id));
                await tx.insert(stockMovements).values({
                  id: crypto.randomUUID(),
                  tenantId: auth.tenantId,
                  sku: line.sku,
                  warehouseId: candidateWh.id,
                  movementType: 'ORDER_ALLOC',
                  qtyDelta: -needed,
                  referenceType: 'SALES_ORDER',
                  referenceId: order.orderNumber,
                  reason: `DOM auto-rebalance for ${order.orderNumber}`,
                  actorEmail: auth.email,
                });
              }

              await tx
                .update(salesOrders)
                .set({
                  warehouseId: candidateWh.id,
                  status: 'ALLOCATED',
                  exceptionReason: null,
                  version: order.version + 1,
                  updatedAt: new Date(),
                })
                .where(eq(salesOrders.id, order.id));

              await tx.insert(orderTimeline).values({
                id: crypto.randomUUID(),
                tenantId: auth.tenantId,
                orderId: order.id,
                eventType: 'DOM_REBALANCED',
                message: `DOM Auto-Rebalanced to ${candidateWh.name} and allocated`,
                actor: auth.email,
              });
            });

            rebalancedOrderNumbers.push(order.orderNumber);
            rerouted = true;
            break;
          }
        }

        if (!rerouted) {
          remainingBlocked.push({
            orderNumber: order.orderNumber,
            reason: order.exceptionReason || 'Insufficient stock across all tenant warehouses',
          });
        }
      }

      if (rebalancedOrderNumbers.length > 0) {
        await eventBus.publish({
          tenantId: auth.tenantId,
          topic: KafkaTopics.OMS_ORDERS,
          partitionKey: auth.tenantId,
          eventType: 'oms.orders.rebalanced',
          sourceModule: 'OMS',
          actor: auth.email,
          summary: `DOM auto-rebalanced ${rebalancedOrderNumbers.length} exception orders`,
          payload: { rebalancedOrderNumbers, remainingCount: remainingBlocked.length },
        });
      }

      res.json(
        ok({
          rebalancedOrderNumbers,
          remainingBlocked,
          rebalancedCount: rebalancedOrderNumbers.length,
        }),
      );
    } catch (err) {
      next(err);
    }
  },
);

// GET /api/v1/dashboard/export?range=7d|30d|90d -> text/csv
analyticsRouter.get('/dashboard/export', async (req, res, next) => {
  try {
    const orders = await db
      .select()
      .from(salesOrders)
      .where(eq(salesOrders.tenantId, req.auth!.tenantId))
      .orderBy(desc(salesOrders.createdAt))
      .limit(5000);

    const header = 'orderNumber,channel,customer,warehouseId,priority,status,itemsCount,totalAmount,createdAt';
    const lines = orders.map((o) =>
      [
        csvCell(o.orderNumber),
        csvCell(o.channel),
        csvCell(o.customer),
        csvCell(o.warehouseId),
        csvCell(o.priority),
        csvCell(o.status),
        csvCell(o.itemsCount),
        csvCell(o.totalAmount),
        csvCell(o.createdAt.toISOString()),
      ].join(','),
    );
    res.setHeader('Content-Type', 'text/csv; charset=utf-8');
    res.setHeader('Content-Disposition', 'attachment; filename="nexus-dashboard-export.csv"');
    res.send([header, ...lines].join('\n'));
  } catch (err) {
    next(err);
  }
});

// ---------- AI DEMAND FORECASTING & CUSTOM DASHBOARD BUILDER (/analytics/*) [Module: ANALYTICS] ----------

// GET /api/v1/analytics/forecast?horizon=4w|6w|12w&upliftPct=0
analyticsRouter.get('/analytics/forecast', requireModule(Modules.ANALYTICS), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const horizon = String(req.query['horizon'] || '6w');
    const weeks = horizon === '4w' ? 4 : horizon === '12w' ? 12 : 6;
    const upliftPct = Number(req.query['upliftPct'] || 0);
    const upliftFactor = 1 + upliftPct / 100;

    const inv = await db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId));
    const orders = await db.select().from(salesOrders).where(eq(salesOrders.tenantId, auth.tenantId));

    const totalDemandBase = Math.max(orders.reduce((s, o) => s + o.itemsCount, 0) * 14, 240);
    const demandCurve = Array.from({ length: weeks + 4 }, (_, idx) => {
      const isHistorical = idx < 4;
      const base = Math.round(totalDemandBase * (0.9 + (idx % 3) * 0.08));
      return {
        week: isHistorical ? `H-${4 - idx}` : `F+${idx - 3}`,
        historical: isHistorical ? base : null,
        forecast: isHistorical ? null : Math.round(base * upliftFactor * (1 + (idx - 3) * 0.03)),
      };
    });

    const stockoutRisks = inv
      .map((item) => {
        const weeklyBurn = Math.max(4, Math.round((item.reorderPoint / 2.5) * upliftFactor));
        const weeksOfSupply = Number((item.available / weeklyBurn).toFixed(1));
        const recommendedReorderQty = Math.max(item.reorderPoint * 2 - item.available, 25);
        return {
          inventoryId: item.id,
          sku: item.sku,
          name: item.name,
          warehouseId: item.warehouseId,
          available: item.available,
          reorderPoint: item.reorderPoint,
          weeklyBurn,
          weeksOfSupply,
          riskLevel: weeksOfSupply < 2 ? 'HIGH' : weeksOfSupply < 4 ? 'MEDIUM' : 'LOW',
          recommendedReorderQty,
          estimatedCost: Number((recommendedReorderQty * item.unitCost).toFixed(2)),
        };
      })
      .sort((a, b) => a.weeksOfSupply - b.weeksOfSupply);

    res.json(
      ok({
        horizon,
        upliftPct,
        demandCurve,
        stockoutRisks,
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/analytics/forecast/auto-draft-pos
analyticsRouter.post('/analytics/forecast/auto-draft-pos', requireModule(Modules.ANALYTICS), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const inv = await db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId));
    const lowStock = inv.filter((i) => i.available <= i.reorderPoint);

    const existingOpenPos = await db
      .select()
      .from(purchaseOrders)
      .where(
        and(
          eq(purchaseOrders.tenantId, auth.tenantId),
          inArray(purchaseOrders.status, ['DRAFT', 'APPROVED']),
        ),
      );

    const openSkuSet = new Set(existingOpenPos.map((p) => `${p.warehouseId}:${p.sku}`));
    const createdPos = [];
    const skippedSkus: string[] = [];

    for (const item of lowStock) {
      const key = `${item.warehouseId}:${item.sku}`;
      if (openSkuSet.has(key)) {
        skippedSkus.push(item.sku);
        continue;
      }
      const qty = Math.max(item.reorderPoint * 2 - item.available, 50);
      const poNumber = `PO-FC-${Date.now().toString().slice(-5)}-${Math.floor(Math.random() * 90 + 10)}`;
      const poId = crypto.randomUUID();
      const [po] = await db
        .insert(purchaseOrders)
        .values({
          id: poId,
          tenantId: auth.tenantId,
          poNumber,
          supplier: 'Forecast Replenishment Vendor',
          warehouseId: item.warehouseId,
          sku: item.sku,
          qty,
          itemsCount: 1,
          totalAmount: Number((qty * item.unitCost).toFixed(2)),
          expectedDate: new Date(Date.now() + 7 * 86400_000).toISOString().slice(0, 10),
          matchStatus: 'PENDING',
          status: 'DRAFT',
        })
        .returning();

      await db.insert(notifications).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        title: `Forecast Draft PO ${poNumber}`,
        message: `AI Forecast drafted ${qty} units of ${item.sku} for ${item.warehouseId}.`,
        type: 'PO_APPROVAL',
        entityType: 'PURCHASE_ORDER',
        entityId: poId,
        status: 'PENDING',
      });

      createdPos.push(po);
      openSkuSet.add(key);
    }

    res.status(201).json(
      ok(
        { draftedCount: createdPos.length, purchaseOrders: createdPos, skippedSkus },
        `Drafted ${createdPos.length} replenishment purchase orders`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/analytics/dashboard-layout
analyticsRouter.get('/analytics/dashboard-layout', requireModule(Modules.ANALYTICS), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [row] = await db
      .select()
      .from(dashboardLayouts)
      .where(and(eq(dashboardLayouts.tenantId, auth.tenantId), eq(dashboardLayouts.userId, auth.userId)))
      .limit(1);

    res.json(ok({ widgets: row ? row.widgets : DEFAULT_WIDGETS }));
  } catch (err) {
    next(err);
  }
});

// PUT /api/v1/analytics/dashboard-layout
analyticsRouter.put('/analytics/dashboard-layout', requireModule(Modules.ANALYTICS), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const widgets = Array.isArray(req.body?.widgets) ? req.body.widgets : DEFAULT_WIDGETS;

    const [existing] = await db
      .select()
      .from(dashboardLayouts)
      .where(and(eq(dashboardLayouts.tenantId, auth.tenantId), eq(dashboardLayouts.userId, auth.userId)))
      .limit(1);

    if (existing) {
      await db
        .update(dashboardLayouts)
        .set({ widgets, updatedAt: new Date() })
        .where(eq(dashboardLayouts.id, existing.id));
    } else {
      await db.insert(dashboardLayouts).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        userId: auth.userId,
        widgets,
      });
    }

    res.json(ok({ widgets }, 'Dashboard layout saved'));
  } catch (err) {
    next(err);
  }
});

// Legacy alias GET /api/v1/analytics/kpis
analyticsRouter.get('/analytics/kpis', requireModule(Modules.ANALYTICS), async (req, res, next) => {
  req.url = '/dashboard/summary';
  next();
});
