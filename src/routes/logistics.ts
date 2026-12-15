import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  carrierRateCards,
  inboundGrns,
  notifications,
  orderTimeline,
  purchaseOrders,
  returnsTable,
  salesOrderLines,
  salesOrders,
  shipments,
  suppliers,
  warehouses,
} from '../db/schema.js';
import {
  assertWarehouseScope,
  requireAuth,
  requireModule,
  requirePermission,
  resolveScopedWarehouseIds,
} from '../middleware/auth.js';
import { idempotencyMiddleware } from '../services/cache.js';
import { eventBus } from '../services/eventBus.js';
import { AppError, KafkaTopics, Modules, Permissions, csvCell, ok } from '../types/api.js';

export const logisticsRouter = Router();
export const procurementRouter = Router();
export const suppliersRouter = Router();

// ---------- TMS / LOGISTICS (/api/v1/logistics/*) [Module: TMS] ----------

logisticsRouter.use(requireAuth, requireModule(Modules.TMS));

// GET /api/v1/logistics/shipments?status=ALL|IN_TRANSIT|NDR|DELIVERED|RTO&carrier=&manifest=&search=
logisticsRouter.get('/shipments', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const status = String(req.query['status'] || 'ALL').toUpperCase();
    const carrier = String(req.query['carrier'] || '').trim().toLowerCase();
    const manifest = String(req.query['manifest'] || '').trim().toLowerCase();
    const search = String(req.query['search'] || '').trim().toLowerCase();

    let rows = await db
      .select()
      .from(shipments)
      .where(eq(shipments.tenantId, auth.tenantId))
      .orderBy(desc(shipments.createdAt));

    if (status && status !== 'ALL') rows = rows.filter((s) => s.status === status);
    if (carrier) rows = rows.filter((s) => s.carrier.toLowerCase().includes(carrier));
    if (manifest) rows = rows.filter((s) => s.manifest.toLowerCase().includes(manifest));
    if (search) {
      rows = rows.filter(
        (s) =>
          s.awb.toLowerCase().includes(search) ||
          s.orderNumber.toLowerCase().includes(search) ||
          s.destination.toLowerCase().includes(search),
      );
    }

    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/logistics/rate-shop { originWarehouse, destination, weightKg }
logisticsRouter.post('/rate-shop', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const weightKg = Math.max(0.5, Number(req.body?.weightKg || 2));
    const cards = await db.select().from(carrierRateCards).where(eq(carrierRateCards.tenantId, auth.tenantId));

    const source =
      cards.length > 0
        ? cards
        : [
            { carrier: 'FedEx', service: 'Priority Overnight', baseRate: 14.5, perKgRate: 2.8, etaDays: 1 },
            { carrier: 'UPS', service: '2nd Day Air', baseRate: 9.8, perKgRate: 1.9, etaDays: 2 },
            { carrier: 'DHL', service: 'Ground Express', baseRate: 6.5, perKgRate: 1.25, etaDays: 4 },
          ];

    const quotes = source
      .map((c) => ({
        carrier: c.carrier,
        service: c.service,
        transitDays: c.etaDays,
        etaDays: c.etaDays,
        weightKg,
        cost: Number((c.baseRate + c.perKgRate * Math.max(0.5, weightKg)).toFixed(2)),
      }))
      .sort((a, b) => a.cost - b.cost);

    res.json(ok(quotes));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/logistics/shipments (permission: TMS.DISPATCH, Idempotency-Key, blocks closed manifest)
logisticsRouter.post(
  '/shipments',
  requirePermission(Permissions.TMS_DISPATCH),
  idempotencyMiddleware,
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const body = req.body ?? {};
      const orderId = String(body.orderId || '').trim();
      const carrier = String(body.carrier || 'FedEx').trim();
      const service = String(body.service || 'Priority Overnight').trim();
      const weightKg = Math.max(0.5, Number(body.weightKg || 2));
      const destination = String(body.destination || 'Customer Hub').trim();
      const manifest = String(
        body.manifest || `MAN-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-01`,
      ).trim();

      // Check if manifest is already closed
      const existingManifest = await db
        .select()
        .from(shipments)
        .where(and(eq(shipments.tenantId, auth.tenantId), eq(shipments.manifest, manifest), eq(shipments.manifestClosed, true)))
        .limit(1);
      if (existingManifest.length > 0) {
        throw new AppError(
          'MANIFEST_ALREADY_CLOSED',
          `Manifest ${manifest} is closed and cannot accept new shipments`,
          [`manifest: ${manifest}`],
          undefined,
          409,
        );
      }

      let orderNumber = String(body.orderNumber || '').trim();
      if (orderId) {
        const [ord] = await db
          .select()
          .from(salesOrders)
          .where(and(eq(salesOrders.id, orderId), eq(salesOrders.tenantId, auth.tenantId)))
          .limit(1);
        if (!ord) throw new AppError('RESOURCE_NOT_FOUND', 'Sales order not found', [], undefined, 404);
        orderNumber = ord.orderNumber;
      }
      if (!orderNumber) {
        throw new AppError('VALIDATION_ERROR', 'orderId or orderNumber is required', [], undefined, 400);
      }

      const awb = `AWB-${carrier.slice(0, 3).toUpperCase()}-${Date.now().toString().slice(-7)}`;
      const cost = Number((9.5 + weightKg * 2.1).toFixed(2));

      const [created] = await db
        .insert(shipments)
        .values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          awb,
          orderNumber,
          carrier,
          service,
          manifest,
          destination,
          eta: new Date(Date.now() + 2 * 86400_000).toISOString().slice(0, 10),
          cost,
          weightKg,
          attempts: 1,
          manifestClosed: false,
          status: 'IN_TRANSIT',
        })
        .returning();

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.TMS_LOGISTICS,
        partitionKey: awb,
        eventType: 'tms.shipment.created',
        sourceModule: 'TMS',
        actor: auth.email,
        summary: `Shipment ${awb} dispatched via ${carrier} (${manifest})`,
        payload: { shipmentId: created.id, awb, orderNumber, carrier, manifest },
      });

      res.status(201).json(ok(created, `Shipment ${awb} created`));
    } catch (err) {
      next(err);
    }
  },
);

// POST /api/v1/logistics/manifests/:manifestCode/close (permission: TMS.DISPATCH)
logisticsRouter.post(
  '/manifests/:manifestCode/close',
  requirePermission(Permissions.TMS_DISPATCH),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const manifestCode = req.params.manifestCode;

      const manifestShipments = await db
        .select()
        .from(shipments)
        .where(and(eq(shipments.tenantId, auth.tenantId), eq(shipments.manifest, manifestCode)));

      if (manifestShipments.length === 0) {
        throw new AppError('RESOURCE_NOT_FOUND', `Manifest '${manifestCode}' not found`, [], undefined, 404);
      }
      if (manifestShipments.every((s) => s.manifestClosed)) {
        throw new AppError('MANIFEST_ALREADY_CLOSED', `Manifest '${manifestCode}' is already closed`, [], undefined, 409);
      }

      const updated = await db
        .update(shipments)
        .set({ manifestClosed: true })
        .where(and(eq(shipments.tenantId, auth.tenantId), eq(shipments.manifest, manifestCode)))
        .returning();

      const totalWeightKg = Number(updated.reduce((s, x) => s + x.weightKg, 0).toFixed(2));
      const totalCost = Number(updated.reduce((s, x) => s + x.cost, 0).toFixed(2));

      res.json(
        ok(
          {
            documentType: 'MANIFEST',
            manifestCode,
            closedAt: new Date().toISOString(),
            closedBy: auth.email,
            carrier: updated[0]?.carrier ?? 'Multi-Carrier',
            shipmentCount: updated.length,
            totalWeightKg,
            totalCost,
            shipments: updated,
          },
          `Manifest ${manifestCode} closed with ${updated.length} shipments`,
        ),
      );
    } catch (err) {
      next(err);
    }
  },
);

// GET /api/v1/logistics/shipments/:id/label (4x6 AWB_LABEL print payload)
logisticsRouter.get('/shipments/:id/label', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [ship] = await db
      .select()
      .from(shipments)
      .where(and(eq(shipments.id, req.params.id), eq(shipments.tenantId, auth.tenantId)))
      .limit(1);
    if (!ship) throw new AppError('RESOURCE_NOT_FOUND', 'Shipment not found', [], undefined, 404);

    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.orderNumber, ship.orderNumber)))
      .limit(1);

    res.json(
      ok({
        documentType: 'AWB_LABEL',
        format: '4x6_THERMAL',
        awb: ship.awb,
        orderNumber: ship.orderNumber,
        carrier: ship.carrier,
        service: ship.service,
        manifest: ship.manifest,
        originWarehouse: order?.warehouseId ?? 'Primary FC',
        customer: order?.customer ?? 'Customer',
        destination: ship.destination,
        boxType: order?.boxType ?? 'Medium Carton (MD)',
        weightKg: ship.weightKg,
        barcode: ship.awb,
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/logistics/shipments/:id/ndr-resolve { action: 'REATTEMPT'|'DELIVERED'|'CONVERT_RTO', notes? }
logisticsRouter.post(
  '/shipments/:id/ndr-resolve',
  requirePermission(Permissions.TMS_DISPATCH),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const action = String(req.body?.action || '').toUpperCase();
      const notes = String(req.body?.notes || '').trim();

      if (!['REATTEMPT', 'DELIVERED', 'CONVERT_RTO'].includes(action)) {
        throw new AppError(
          'VALIDATION_ERROR',
          'action must be REATTEMPT, DELIVERED, or CONVERT_RTO',
          [],
          { action: 'Invalid action' },
          400,
        );
      }

      const [ship] = await db
        .select()
        .from(shipments)
        .where(and(eq(shipments.id, req.params.id), eq(shipments.tenantId, auth.tenantId)))
        .limit(1);
      if (!ship) throw new AppError('RESOURCE_NOT_FOUND', 'Shipment not found', [], undefined, 404);

      if (action === 'REATTEMPT') {
        const [updated] = await db
          .update(shipments)
          .set({
            status: 'IN_TRANSIT',
            attempts: ship.attempts + 1,
            ndrReason: notes || ship.ndrReason,
          })
          .where(eq(shipments.id, ship.id))
          .returning();

        res.json(ok({ shipment: updated }, `Reattempt #${updated.attempts} scheduled for ${ship.awb}`));
        return;
      }

      if (action === 'DELIVERED') {
        const updated = await db.transaction(async (tx) => {
          const [s] = await tx
            .update(shipments)
            .set({ status: 'DELIVERED', ndrReason: null })
            .where(eq(shipments.id, ship.id))
            .returning();

          const [ord] = await tx
            .select()
            .from(salesOrders)
            .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.orderNumber, ship.orderNumber)))
            .limit(1);
          if (ord) {
            await tx
              .update(salesOrders)
              .set({ status: 'DELIVERED', updatedAt: new Date() })
              .where(eq(salesOrders.id, ord.id));
            await tx.insert(orderTimeline).values({
              id: crypto.randomUUID(),
              tenantId: auth.tenantId,
              orderId: ord.id,
              eventType: 'SHIPMENT_DELIVERED',
              message: `Shipment ${ship.awb} delivered${notes ? ` (${notes})` : ''}`,
              actor: auth.email,
            });
          }
          return s;
        });

        res.json(ok({ shipment: updated }, `Shipment ${ship.awb} marked DELIVERED`));
        return;
      }

      // CONVERT_RTO -> atomically auto-creates a SINGLE idempotent RMA guarded by unique source_shipment_id
      const result = await db.transaction(async (tx) => {
        const [updatedShip] = await tx
          .update(shipments)
          .set({
            status: 'RTO',
            ndrReason: notes || ship.ndrReason || 'Converted to RTO after NDR',
          })
          .where(eq(shipments.id, ship.id))
          .returning();

        const [existingRma] = await tx
          .select()
          .from(returnsTable)
          .where(and(eq(returnsTable.tenantId, auth.tenantId), eq(returnsTable.sourceShipmentId, ship.id)))
          .limit(1);

        if (existingRma) {
          return { shipment: updatedShip, rma: existingRma, idempotentHit: true };
        }

        const [ord] = await tx
          .select()
          .from(salesOrders)
          .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.orderNumber, ship.orderNumber)))
          .limit(1);

        let sku = 'SKU-RTO';
        let qty = 1;
        let refundAmount = ord?.totalAmount ?? 0;
        let warehouseId = ord?.warehouseId ?? 'wh-newark-02';

        if (ord) {
          const [firstLine] = await tx
            .select()
            .from(salesOrderLines)
            .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, ord.id)))
            .limit(1);
          if (firstLine) {
            sku = firstLine.sku;
            qty = firstLine.qty;
            refundAmount = Number((firstLine.qty * firstLine.price).toFixed(2));
          }
        }

        const [rma] = await tx
          .insert(returnsTable)
          .values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            rmaNumber: `RMA-RTO-${Date.now().toString().slice(-6)}`,
            orderNumber: ship.orderNumber,
            sku,
            warehouseId,
            reason: notes || ship.ndrReason || 'RTO Auto-Return from Undeliverable Shipment',
            qty,
            refundAmount,
            qcStatus: 'PENDING',
            status: 'REQUESTED',
            sourceShipmentId: ship.id,
          })
          .returning();

        return { shipment: updatedShip, rma, idempotentHit: false };
      });

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.RETURNS_RMA,
        partitionKey: result.rma.rmaNumber,
        eventType: 'tms.shipment.converted_rto',
        sourceModule: 'TMS',
        actor: auth.email,
        summary: `Shipment ${ship.awb} converted to RTO -> RMA ${result.rma.rmaNumber}`,
        payload: { shipmentId: ship.id, awb: ship.awb, rmaId: result.rma.id, rmaNumber: result.rma.rmaNumber },
      });

      res.json(ok(result, `Shipment ${ship.awb} converted to RTO and linked to RMA ${result.rma.rmaNumber}`));
    } catch (err) {
      next(err);
    }
  },
);

// ---------- PROCUREMENT & PURCHASE ORDERS (/api/v1/procurement/*) [Module: PROCUREMENT] ----------

procurementRouter.use(requireAuth, requireModule(Modules.PROCUREMENT));

procurementRouter.get('/purchase-orders', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const status = String(req.query['status'] || '').toUpperCase();
    const supplierFilter = String(req.query['supplier'] || '').trim().toLowerCase();
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const search = String(req.query['search'] || '').trim().toLowerCase();

    const [scopedWhIds, whRows, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId)),
      db.select().from(purchaseOrders).where(eq(purchaseOrders.tenantId, auth.tenantId)).orderBy(desc(purchaseOrders.createdAt)),
    ]);

    const whMap = new Map(whRows.map((w) => [w.id, w.name]));
    let mapped = rows.map((p) => ({ ...p, warehouse: whMap.get(p.warehouseId) ?? p.warehouseId }));
    if (scopedWhIds) mapped = mapped.filter((p) => scopedWhIds.includes(p.warehouseId));
    if (status && status !== 'ALL') mapped = mapped.filter((p) => p.status === status);
    if (supplierFilter) mapped = mapped.filter((p) => p.supplier.toLowerCase().includes(supplierFilter));
    if (warehouseFilter) mapped = mapped.filter((p) => p.warehouseId.toLowerCase() === warehouseFilter || p.warehouse.toLowerCase().includes(warehouseFilter));
    if (search) {
      mapped = mapped.filter(
        (p) =>
          p.poNumber.toLowerCase().includes(search) ||
          p.sku.toLowerCase().includes(search) ||
          p.supplier.toLowerCase().includes(search),
      );
    }

    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

procurementRouter.get('/purchase-orders/export-csv', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(purchaseOrders)
      .where(eq(purchaseOrders.tenantId, req.auth!.tenantId))
      .orderBy(desc(purchaseOrders.createdAt))
      .limit(5000);

    const header = 'poNumber,supplier,warehouseId,sku,qty,totalAmount,expectedDate,matchStatus,status';
    const csvLines = rows.map((p) =>
      [
        csvCell(p.poNumber),
        csvCell(p.supplier),
        csvCell(p.warehouseId),
        csvCell(p.sku),
        csvCell(p.qty),
        csvCell(p.totalAmount),
        csvCell(p.expectedDate),
        csvCell(p.matchStatus),
        csvCell(p.status),
      ].join(','),
    );
    res.setHeader('Content-Type', 'text/csv; charset=utf-8');
    res.setHeader('Content-Disposition', 'attachment; filename="nexus-purchase-orders.csv"');
    res.send([header, ...csvLines].join('\n'));
  } catch (err) {
    next(err);
  }
});

procurementRouter.post('/purchase-orders', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const supplier = String(body.supplier || '').trim();
    const sku = String(body.sku || '').trim();
    const qty = Number.parseInt(String(body.qty || '0'), 10);
    const totalAmount = Number(body.totalAmount || 0);
    const warehouseInput = String(body.warehouse || body.warehouseId || '').trim();

    if (!supplier || !sku || qty <= 0) {
      throw new AppError('VALIDATION_ERROR', 'supplier, sku, and positive qty are required', [], undefined, 400);
    }

    const whRows = await db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId));
    const wh = whRows.find(
      (w) =>
        w.id.toLowerCase() === warehouseInput.toLowerCase() ||
        w.name.toLowerCase() === warehouseInput.toLowerCase(),
    );
    const warehouseId = wh?.id || warehouseInput || whRows[0]?.id || 'wh-newark-02';
    await assertWarehouseScope(auth, warehouseId);

    const poId = crypto.randomUUID();
    const poNumber = `PO-${Date.now().toString().slice(-6)}`;

    const [created] = await db
      .insert(purchaseOrders)
      .values({
        id: poId,
        tenantId: auth.tenantId,
        poNumber,
        supplier,
        warehouseId,
        sku,
        qty,
        itemsCount: Number(body.itemsCount || 1),
        totalAmount,
        expectedDate: String(body.expectedDate || new Date(Date.now() + 7 * 86400_000).toISOString().slice(0, 10)),
        matchStatus: 'PENDING',
        status: 'DRAFT',
      })
      .returning();

    await db.insert(notifications).values({
      id: crypto.randomUUID(),
      tenantId: auth.tenantId,
      title: `Approve PO ${poNumber}`,
      message: `${supplier} — ${qty} units of ${sku} ($${totalAmount}) awaiting approval.`,
      type: 'PO_APPROVAL',
      entityType: 'PURCHASE_ORDER',
      entityId: poId,
      status: 'PENDING',
    });

    res.status(201).json(ok({ ...created, warehouse: wh?.name ?? warehouseId }, `Draft PO ${poNumber} created`));
  } catch (err) {
    next(err);
  }
});

procurementRouter.post('/purchase-orders/:id/approve', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [po] = await db
      .select()
      .from(purchaseOrders)
      .where(and(eq(purchaseOrders.id, req.params.id), eq(purchaseOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!po) throw new AppError('RESOURCE_NOT_FOUND', 'Purchase Order not found', [], undefined, 404);
    if (po.status !== 'DRAFT') {
      throw new AppError('INVALID_STATE_TRANSITION', `PO ${po.poNumber} is ${po.status}; only DRAFT POs can be approved`, [], undefined, 409);
    }

    const [updated] = await db
      .update(purchaseOrders)
      .set({ status: 'APPROVED' })
      .where(eq(purchaseOrders.id, po.id))
      .returning();

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.PROCUREMENT_PO,
      partitionKey: po.poNumber,
      eventType: 'procurement.po.approved',
      sourceModule: 'PROCUREMENT',
      actor: auth.email,
      summary: `PO ${po.poNumber} approved ($${po.totalAmount})`,
      payload: { poId: po.id, poNumber: po.poNumber },
    });

    res.json(ok(updated, `PO ${po.poNumber} approved`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/procurement/purchase-orders/:id/send-asn { dock } -> creates InboundGrn + IN_TRANSIT
procurementRouter.post('/purchase-orders/:id/send-asn', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const dock = String(req.body?.dock || 'Dock-02').trim();
    const [po] = await db
      .select()
      .from(purchaseOrders)
      .where(and(eq(purchaseOrders.id, req.params.id), eq(purchaseOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!po) throw new AppError('RESOURCE_NOT_FOUND', 'Purchase Order not found', [], undefined, 404);
    if (po.status !== 'APPROVED') {
      throw new AppError('INVALID_STATE_TRANSITION', `PO ${po.poNumber} must be APPROVED before sending ASN`, [], undefined, 409);
    }

    const result = await db.transaction(async (tx) => {
      const [updatedPo] = await tx
        .update(purchaseOrders)
        .set({ status: 'IN_TRANSIT' })
        .where(eq(purchaseOrders.id, po.id))
        .returning();

      const [grn] = await tx
        .insert(inboundGrns)
        .values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          grnNumber: `GRN-${Date.now().toString().slice(-6)}`,
          poNumber: po.poNumber,
          supplier: po.supplier,
          warehouseId: po.warehouseId,
          sku: po.sku,
          receivedQty: 0,
          expectedQty: po.qty,
          dock,
          putawayBin: 'RCV-STG-01',
          status: 'PENDING',
        })
        .returning();

      return { po: updatedPo, grn };
    });

    res.status(201).json(ok(result, `ASN dispatched and GRN ${result.grn.grnNumber} scheduled at ${dock}`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/procurement/purchase-orders/:id/three-way-match { invoiceNumber, invoiceAmount, invoiceQty }
procurementRouter.post('/purchase-orders/:id/three-way-match', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const invoiceNumber = String(req.body?.invoiceNumber || '').trim();
    const invoiceAmount = Number(req.body?.invoiceAmount);
    const invoiceQty = Number(req.body?.invoiceQty);

    if (!invoiceNumber || !Number.isFinite(invoiceAmount) || !Number.isFinite(invoiceQty)) {
      throw new AppError('VALIDATION_ERROR', 'invoiceNumber, invoiceAmount, and invoiceQty are required', [], undefined, 400);
    }

    const [po] = await db
      .select()
      .from(purchaseOrders)
      .where(and(eq(purchaseOrders.id, req.params.id), eq(purchaseOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!po) throw new AppError('RESOURCE_NOT_FOUND', 'Purchase Order not found', [], undefined, 404);

    const [grn] = await db
      .select()
      .from(inboundGrns)
      .where(and(eq(inboundGrns.tenantId, auth.tenantId), eq(inboundGrns.poNumber, po.poNumber)))
      .limit(1);

    const receivedQty = grn ? grn.receivedQty : po.qty;
    const amountDiffPct = po.totalAmount > 0 ? Math.abs(invoiceAmount - po.totalAmount) / po.totalAmount : 0;
    const qtyDiffPct = receivedQty > 0 ? Math.abs(invoiceQty - receivedQty) / receivedQty : 0;
    const matched = amountDiffPct <= 0.01 && qtyDiffPct <= 0.01;
    const matchStatus = matched ? 'MATCHED' : 'DISPUTED';

    const [updated] = await db
      .update(purchaseOrders)
      .set({ matchStatus })
      .where(eq(purchaseOrders.id, po.id))
      .returning();

    res.json(
      ok(
        {
          purchaseOrder: updated,
          invoiceNumber,
          poAmount: po.totalAmount,
          invoiceAmount,
          grnReceivedQty: receivedQty,
          invoiceQty,
          tolerancePct: 1,
          matchStatus,
        },
        matched ? '3-way match passed within +/-1% tolerance' : '3-way match exceeded +/-1% tolerance -> DISPUTED',
      ),
    );
  } catch (err) {
    next(err);
  }
});

// ---------- SUPPLIERS (/api/v1/suppliers/*) [Module: PROCUREMENT] ----------

suppliersRouter.use(requireAuth, requireModule(Modules.PROCUREMENT));

suppliersRouter.get('/', async (req, res, next) => {
  try {
    const search = String(req.query['search'] || '').trim().toLowerCase();
    let rows = await db
      .select()
      .from(suppliers)
      .where(eq(suppliers.tenantId, req.auth!.tenantId))
      .orderBy(desc(suppliers.createdAt));

    if (search) {
      rows = rows.filter(
        (s) =>
          s.code.toLowerCase().includes(search) ||
          s.name.toLowerCase().includes(search) ||
          s.category.toLowerCase().includes(search),
      );
    }
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

suppliersRouter.post('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const code = String(body.code || '').trim().toUpperCase();
    const name = String(body.name || '').trim();
    if (!code || !name) {
      throw new AppError('VALIDATION_ERROR', 'code and name are required', [], undefined, 400);
    }

    const existing = await db
      .select()
      .from(suppliers)
      .where(and(eq(suppliers.tenantId, auth.tenantId), eq(suppliers.code, code)))
      .limit(1);
    if (existing.length > 0) {
      throw new AppError('DUPLICATE_SUPPLIER_CODE', `Supplier code '${code}' already exists`, [], undefined, 409);
    }

    const [created] = await db
      .insert(suppliers)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        code,
        name,
        category: String(body.category || 'Electronics'),
        leadTimeDays: Number(body.leadTimeDays || 7),
        onTimePct: Number(body.onTimePct || 96.5),
        qualityScore: Number(body.qualityScore || 98.0),
        activePos: 0,
        paymentTerms: String(body.paymentTerms || 'Net 30'),
        status: 'ACTIVE',
      })
      .returning();

    res.status(201).json(ok(created, `Supplier ${name} onboarded`));
  } catch (err) {
    next(err);
  }
});

suppliersRouter.patch('/:id', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const updates: Partial<typeof suppliers.$inferInsert> = {};
    if (typeof body.name === 'string') updates.name = body.name.trim();
    if (typeof body.category === 'string') updates.category = body.category.trim();
    if (typeof body.leadTimeDays === 'number') updates.leadTimeDays = body.leadTimeDays;
    if (typeof body.onTimePct === 'number') updates.onTimePct = body.onTimePct;
    if (typeof body.qualityScore === 'number') updates.qualityScore = body.qualityScore;
    if (typeof body.paymentTerms === 'string') updates.paymentTerms = body.paymentTerms;
    if (['ACTIVE', 'PENDING'].includes(body.status)) updates.status = body.status;

    const [updated] = await db
      .update(suppliers)
      .set(updates)
      .where(and(eq(suppliers.id, req.params.id), eq(suppliers.tenantId, auth.tenantId)))
      .returning();
    if (!updated) throw new AppError('RESOURCE_NOT_FOUND', 'Supplier not found', [], undefined, 404);
    res.json(ok(updated, 'Supplier updated'));
  } catch (err) {
    next(err);
  }
});
