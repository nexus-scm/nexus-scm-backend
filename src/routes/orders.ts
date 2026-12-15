import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq, inArray, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  customers,
  inventoryBalances,
  orderTimeline,
  salesOrderLines,
  salesOrders,
  shipments,
  stockMovements,
  tenants,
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
import { AppError, KafkaTopics, Modules, Permissions, csvCell, ok, paginate } from '../types/api.js';

export const ordersRouter = Router();

ordersRouter.use(requireAuth, requireModule(Modules.OMS));

async function resolveWarehouseId(tenantId: string, warehouseInput: string): Promise<{ id: string; name: string }> {
  const input = warehouseInput.trim();
  const whRows = await db.select().from(warehouses).where(eq(warehouses.tenantId, tenantId));
  const found = whRows.find(
    (w) =>
      w.id.toLowerCase() === input.toLowerCase() ||
      w.name.toLowerCase() === input.toLowerCase() ||
      w.code.toLowerCase() === input.toLowerCase(),
  );
  if (found) return { id: found.id, name: found.name };
  if (whRows.length > 0 && !input) return { id: whRows[0].id, name: whRows[0].name };
  return { id: input || 'wh-default', name: input || 'Default Warehouse' };
}

async function hydrateOrders(tenantId: string, orderRows: Array<typeof salesOrders.$inferSelect>) {
  if (orderRows.length === 0) return [];
  const orderIds = orderRows.map((o) => o.id);
  const [lines, events, whRows] = await Promise.all([
    db
      .select()
      .from(salesOrderLines)
      .where(and(eq(salesOrderLines.tenantId, tenantId), inArray(salesOrderLines.orderId, orderIds))),
    db
      .select()
      .from(orderTimeline)
      .where(and(eq(orderTimeline.tenantId, tenantId), inArray(orderTimeline.orderId, orderIds)))
      .orderBy(orderTimeline.createdAt),
    db.select().from(warehouses).where(eq(warehouses.tenantId, tenantId)),
  ]);

  const whMap = new Map(whRows.map((w) => [w.id, w.name]));

  return orderRows.map((o) => ({
    ...o,
    slaDueAt: o.slaDueAt.getTime(),
    warehouse: whMap.get(o.warehouseId) ?? o.warehouseId,
    lines: lines
      .filter((l) => l.orderId === o.id)
      .map((l) => ({ sku: l.sku, name: l.name, qty: l.qty, allocated: l.allocated, price: l.price })),
    timeline: events
      .filter((e) => e.orderId === o.id)
      .map((e) => ({ ts: e.createdAt.toISOString(), actor: e.actor, event: e.message })),
  }));
}

async function allocateSingleOrder(tenantId: string, orderId: string, actorEmail: string) {
  return db.transaction(async (tx) => {
    const [order] = await tx
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, orderId), eq(salesOrders.tenantId, tenantId)))
      .limit(1);
    if (!order) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Sales order not found', [], undefined, 404);
    }
    if (['SHIPPED', 'DELIVERED', 'CANCELLED'].includes(order.status)) {
      throw new AppError('INVALID_STATE_TRANSITION', `Cannot allocate order in ${order.status} status`, [], undefined, 409);
    }

    const lines = await tx
      .select()
      .from(salesOrderLines)
      .where(and(eq(salesOrderLines.tenantId, tenantId), eq(salesOrderLines.orderId, order.id)));

    const shortages: string[] = [];
    let allocatedAny = false;
    let fullyAllocated = true;

    for (const line of lines) {
      const needed = line.qty - line.allocated;
      if (needed <= 0) continue;

      // SELECT ... FOR UPDATE row lock to prevent concurrent overselling
      const lockedRes = await tx.execute(
        sql`SELECT id, on_hand, reserved, available, reorder_point, unit_cost, version
            FROM inventory_balances
            WHERE tenant_id = ${tenantId} AND warehouse_id = ${order.warehouseId} AND sku = ${line.sku}
            FOR UPDATE`,
      );
      const bal = lockedRes.rows[0] as
        | {
            id: string;
            on_hand: number;
            reserved: number;
            available: number;
            reorder_point: number;
            unit_cost: number;
            version: number;
          }
        | undefined;

      if (!bal || bal.available < needed) {
        fullyAllocated = false;
        const avail = bal ? bal.available : 0;
        shortages.push(`${line.sku} (available: ${avail}, requested: ${needed})`);
        continue;
      }

      const nextReserved = bal.reserved + needed;
      const nextAvailable = bal.on_hand - nextReserved;
      const nextStatus =
        nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorder_point ? 'LOW_STOCK' : 'IN_STOCK';

      await tx
        .update(inventoryBalances)
        .set({
          reserved: nextReserved,
          available: nextAvailable,
          status: nextStatus,
          version: bal.version + 1,
          updatedAt: new Date(),
        })
        .where(eq(inventoryBalances.id, bal.id));

      await tx
        .update(salesOrderLines)
        .set({ allocated: line.qty })
        .where(eq(salesOrderLines.id, line.id));

      await tx.insert(stockMovements).values({
        id: crypto.randomUUID(),
        tenantId,
        sku: line.sku,
        warehouseId: order.warehouseId,
        movementType: 'ORDER_ALLOC',
        qtyDelta: -needed,
        referenceType: 'SALES_ORDER',
        referenceId: order.orderNumber,
        reason: `Order allocation (${order.orderNumber})`,
        actorEmail,
      });

      allocatedAny = true;
    }

    const nextOrderStatus = fullyAllocated
      ? 'ALLOCATED'
      : allocatedAny
        ? 'PARTIALLY_ALLOCATED'
        : 'EXCEPTION';
    const exceptionReason = fullyAllocated
      ? null
      : `Insufficient stock at ${order.warehouseId}: ${shortages.join('; ')}`;

    const [updated] = await tx
      .update(salesOrders)
      .set({
        status: nextOrderStatus,
        exceptionReason,
        version: order.version + 1,
        updatedAt: new Date(),
      })
      .where(eq(salesOrders.id, order.id))
      .returning();

    await tx.insert(orderTimeline).values({
      id: crypto.randomUUID(),
      tenantId,
      orderId: order.id,
      eventType: fullyAllocated ? 'ALLOCATED' : 'ALLOCATION_EXCEPTION',
      message: fullyAllocated
        ? `Allocated all lines at ${order.warehouseId}`
        : `Allocation exception: ${exceptionReason}`,
      actor: actorEmail,
    });

    return { order: updated, fullyAllocated, shortages };
  });
}

// GET /api/v1/orders
ordersRouter.get('/', requirePermission(Permissions.OMS_ORDER_READ), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const status = String(req.query['status'] || 'ALL').toUpperCase();
    const channel = String(req.query['channel'] || '');
    const priority = String(req.query['priority'] || '').toUpperCase();
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const search = String(req.query['search'] || '').trim().toLowerCase();
    const page = Math.max(0, Number.parseInt(String(req.query['page'] || '0'), 10) || 0);
    const size = Math.min(200, Math.max(1, Number.parseInt(String(req.query['size'] || '25'), 10) || 25));

    const scopedWhIds = await resolveScopedWarehouseIds(auth);
    const rows = await db
      .select()
      .from(salesOrders)
      .where(eq(salesOrders.tenantId, auth.tenantId))
      .orderBy(desc(salesOrders.createdAt));

    let hydrated = await hydrateOrders(auth.tenantId, rows);
    if (scopedWhIds) {
      hydrated = hydrated.filter((o) => scopedWhIds.includes(o.warehouseId));
    }
    if (status && status !== 'ALL') {
      hydrated = hydrated.filter((o) => o.status === status);
    }
    if (channel && channel !== 'ALL') {
      hydrated = hydrated.filter((o) => o.channel.toLowerCase() === channel.toLowerCase());
    }
    if (priority && priority !== 'ALL') {
      hydrated = hydrated.filter((o) => o.priority === priority);
    }
    if (warehouseFilter && warehouseFilter !== 'all') {
      hydrated = hydrated.filter(
        (o) =>
          o.warehouseId.toLowerCase() === warehouseFilter ||
          o.warehouse.toLowerCase().includes(warehouseFilter),
      );
    }
    if (search) {
      hydrated = hydrated.filter(
        (o) =>
          o.orderNumber.toLowerCase().includes(search) ||
          o.customer.toLowerCase().includes(search) ||
          (o.awb && o.awb.toLowerCase().includes(search)),
      );
    }

    const slice = hydrated.slice(page * size, (page + 1) * size);
    res.json(ok(paginate(slice, page, size, hydrated.length)));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/orders/export-csv
ordersRouter.get('/export-csv', requirePermission(Permissions.OMS_ORDER_READ), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const scopedWhIds = await resolveScopedWarehouseIds(auth);
    const rows = await db
      .select()
      .from(salesOrders)
      .where(eq(salesOrders.tenantId, auth.tenantId))
      .orderBy(desc(salesOrders.createdAt))
      .limit(5000);
    let hydrated = await hydrateOrders(auth.tenantId, rows);
    if (scopedWhIds) {
      hydrated = hydrated.filter((o) => scopedWhIds.includes(o.warehouseId));
    }

    const header = 'orderNumber,channel,customer,warehouse,priority,status,itemsCount,totalAmount,awb,carrier,slaDeadline';
    const csvLines = hydrated.map((o) =>
      [
        csvCell(o.orderNumber),
        csvCell(o.channel),
        csvCell(o.customer),
        csvCell(o.warehouse),
        csvCell(o.priority),
        csvCell(o.status),
        csvCell(o.itemsCount),
        csvCell(o.totalAmount),
        csvCell(o.awb ?? ''),
        csvCell(o.carrier ?? ''),
        csvCell(o.slaDeadline),
      ].join(','),
    );
    res.setHeader('Content-Type', 'text/csv; charset=utf-8');
    res.setHeader('Content-Disposition', 'attachment; filename="nexus-orders.csv"');
    res.send([header, ...csvLines].join('\n'));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/orders/:id
ordersRouter.get('/:id', requirePermission(Permissions.OMS_ORDER_READ), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!order) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Sales order not found', [], undefined, 404);
    }
    await assertWarehouseScope(auth, order.warehouseId);
    const [hydrated] = await hydrateOrders(auth.tenantId, [order]);
    res.json(ok(hydrated));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/orders/:id/documents/invoice (Tax Invoice & Packing Slip matching PrintDocumentModal)
ordersRouter.get('/:id/documents/invoice', requirePermission(Permissions.OMS_ORDER_READ), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!order) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Sales order not found', [], undefined, 404);
    }
    await assertWarehouseScope(auth, order.warehouseId);
    const [hydrated] = await hydrateOrders(auth.tenantId, [order]);

    const lineSubtotals = hydrated.lines.map((l) => ({
      ...l,
      subtotal: Number((l.qty * l.price).toFixed(2)),
    }));
    const subtotal = Number(lineSubtotals.reduce((s, l) => s + l.subtotal, 0).toFixed(2));
    const taxRatePct = 18;
    const taxAmount = Number((subtotal * 0.18).toFixed(2));
    const grandTotal = Number((subtotal + taxAmount).toFixed(2));

    res.json(
      ok({
        documentType: 'TAX_INVOICE_PACKING_SLIP',
        invoiceNumber: `INV-${order.orderNumber}`,
        issuedAt: new Date().toISOString(),
        tenant: {
          name: auth.tenant.name,
          portalName: auth.tenant.portalName,
          taxId: `GSTIN-${auth.tenant.code}-27AAACN0192A1Z5`,
          region: auth.tenant.region,
        },
        order: hydrated,
        lines: lineSubtotals,
        subtotal,
        taxRatePct,
        taxAmount,
        grandTotal,
        barcode: `NX-${order.orderNumber}`,
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders (permission: OMS.ORDER.CREATE, Idempotency-Key, orderQuota, B2B creditLimit)
ordersRouter.post(
  '/',
  requirePermission(Permissions.OMS_ORDER_CREATE),
  idempotencyMiddleware,
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const body = req.body ?? {};
      const customer = String(body.customer || '').trim();
      const channel = String(body.channel || 'Direct').trim();
      const priority = ['STANDARD', 'EXPRESS', 'SAME_DAY'].includes(body.priority) ? body.priority : 'STANDARD';
      const rawLines: Array<{ sku: string; name?: string; qty: number; price: number }> = Array.isArray(body.lines)
        ? body.lines
        : [];

      if (!customer || rawLines.length === 0) {
        throw new AppError('VALIDATION_ERROR', 'customer and at least one line item are required', [], {
          customer: !customer ? 'Required' : '',
          lines: rawLines.length === 0 ? 'At least one line required' : '',
        }, 400);
      }

      // Check monthly order quota
      const [tenant] = await db.select().from(tenants).where(eq(tenants.id, auth.tenantId)).limit(1);
      if (tenant && tenant.monthlyOrders >= tenant.orderQuota) {
        throw new AppError(
          'MONTHLY_ORDER_QUOTA_EXCEEDED',
          `Monthly order quota (${tenant.orderQuota}) reached on ${tenant.plan} plan`,
          [`monthlyOrders: ${tenant.monthlyOrders}`, `orderQuota: ${tenant.orderQuota}`],
          undefined,
          422,
        );
      }

      const wh = await resolveWarehouseId(auth.tenantId, String(body.warehouseId || body.warehouse || ''));
      await assertWarehouseScope(auth, wh.id);

      const itemsCount = rawLines.reduce((s, l) => s + Math.max(1, Number(l.qty || 1)), 0);
      const totalAmount = Number(
        rawLines.reduce((s, l) => s + Math.max(1, Number(l.qty || 1)) * Math.max(0, Number(l.price || 0)), 0).toFixed(2),
      );

      // B2B credit limit enforcement
      const [custRecord] = await db
        .select()
        .from(customers)
        .where(and(eq(customers.tenantId, auth.tenantId), eq(customers.name, customer)))
        .limit(1);

      if (custRecord && (channel === 'B2B EDI' || custRecord.segment === 'B2B Enterprise' || custRecord.segment === 'Wholesale')) {
        if (custRecord.creditLimit > 0 && custRecord.creditUsed + totalAmount > custRecord.creditLimit) {
          throw new AppError(
            'CUSTOMER_CREDIT_EXCEEDED',
            `Order total ($${totalAmount}) exceeds remaining credit limit ($${(custRecord.creditLimit - custRecord.creditUsed).toFixed(2)}) for ${customer}`,
            [`creditLimit: ${custRecord.creditLimit}`, `creditUsed: ${custRecord.creditUsed}`, `orderTotal: ${totalAmount}`],
            undefined,
            422,
          );
        }
      }

      const slaHours = priority === 'SAME_DAY' ? 4 : priority === 'EXPRESS' ? 12 : 24;
      const slaDueAt = new Date(Date.now() + slaHours * 3600_000);
      const orderId = crypto.randomUUID();
      const orderNumber =
        typeof body.orderNumber === 'string' && body.orderNumber.trim()
          ? body.orderNumber.trim()
          : `ORD-${Date.now().toString().slice(-6)}-${Math.floor(Math.random() * 90 + 10)}`;

      const created = await db.transaction(async (tx) => {
        const [ord] = await tx
          .insert(salesOrders)
          .values({
            id: orderId,
            tenantId: auth.tenantId,
            orderNumber,
            channel,
            customer,
            warehouseId: wh.id,
            itemsCount,
            totalAmount,
            slaDeadline: `${slaHours}h remaining`,
            slaDueAt,
            priority,
            status: 'NEW',
          })
          .returning();

        for (const l of rawLines) {
          await tx.insert(salesOrderLines).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            orderId,
            sku: String(l.sku).trim(),
            name: String(l.name || l.sku).trim(),
            qty: Math.max(1, Number(l.qty || 1)),
            allocated: 0,
            price: Math.max(0, Number(l.price || 0)),
          });
        }

        await tx.insert(orderTimeline).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          orderId,
          eventType: 'ORDER_CREATED',
          message: `Order ${orderNumber} created via ${channel} (${priority}) at ${wh.name}`,
          actor: auth.email,
        });

        await tx
          .update(tenants)
          .set({ monthlyOrders: sql`${tenants.monthlyOrders} + 1` })
          .where(eq(tenants.id, auth.tenantId));

        if (custRecord) {
          await tx
            .update(customers)
            .set({
              ordersYtd: custRecord.ordersYtd + 1,
              creditUsed: Number((custRecord.creditUsed + totalAmount).toFixed(2)),
            })
            .where(eq(customers.id, custRecord.id));
        }

        return ord;
      });

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.OMS_ORDERS,
        partitionKey: created.orderNumber,
        eventType: 'oms.order.created',
        sourceModule: 'OMS',
        actor: auth.email,
        summary: `Order ${created.orderNumber} created for ${customer} ($${totalAmount})`,
        payload: { orderId: created.id, orderNumber: created.orderNumber, warehouseId: wh.id, totalAmount },
      });

      const [hydrated] = await hydrateOrders(auth.tenantId, [created]);
      res.status(201).json(ok(hydrated, `Order ${orderNumber} created`));
    } catch (err) {
      next(err);
    }
  },
);

// POST /api/v1/orders/import-csv (headers: customer,channel,warehouse,priority,sku,productName,qty,price; max 5000 rows)
ordersRouter.post('/import-csv', requirePermission(Permissions.OMS_ORDER_CREATE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const rawCsv = typeof req.body === 'string' ? req.body : String(req.body?.csv || '');
    if (!rawCsv.trim()) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV payload is empty', [], undefined, 400);
    }

    const lines = rawCsv.trim().split(/\r?\n/);
    if (lines.length < 2) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV must include header and at least one data row', [], undefined, 400);
    }
    if (lines.length - 1 > 5000) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV exceeds maximum limit of 5,000 rows per upload', [], undefined, 400);
    }

    const headers = lines[0].split(',').map((h) => h.trim().toLowerCase());
    const requiredCols = ['customer', 'channel', 'warehouse', 'priority', 'sku', 'productname', 'qty', 'price'];
    const missingCols = requiredCols.filter((c) => !headers.includes(c));
    if (missingCols.length > 0) {
      throw new AppError('INVALID_CSV_FORMAT', `Missing required CSV columns: ${missingCols.join(', ')}`, [], undefined, 400);
    }

    let importedCount = 0;
    const failedRows: Array<{ row: number; reason: string }> = [];

    for (let i = 1; i < lines.length; i++) {
      const cols = lines[i].split(',').map((c) => c.trim().replace(/^"|"$/g, ''));
      const rec: Record<string, string> = {};
      headers.forEach((h, idx) => {
        rec[h] = cols[idx] ?? '';
      });

      const qty = Number.parseInt(rec['qty'] || '0', 10);
      const price = Number.parseFloat(rec['price'] || '0');
      if (!rec['customer'] || !rec['sku'] || !Number.isFinite(qty) || qty <= 0) {
        failedRows.push({ row: i + 1, reason: 'Invalid customer, sku, or qty' });
        continue;
      }

      try {
        const wh = await resolveWarehouseId(auth.tenantId, rec['warehouse'] || '');
        await assertWarehouseScope(auth, wh.id);
        const priority = ['STANDARD', 'EXPRESS', 'SAME_DAY'].includes(rec['priority'].toUpperCase())
          ? rec['priority'].toUpperCase()
          : 'STANDARD';
        const slaHours = priority === 'SAME_DAY' ? 4 : priority === 'EXPRESS' ? 12 : 24;
        const orderId = crypto.randomUUID();
        const orderNumber = `ORD-CSV-${Date.now().toString().slice(-5)}-${i}`;
        const totalAmount = Number((qty * Math.max(0, price)).toFixed(2));

        await db.transaction(async (tx) => {
          await tx.insert(salesOrders).values({
            id: orderId,
            tenantId: auth.tenantId,
            orderNumber,
            channel: rec['channel'] || 'Direct',
            customer: rec['customer'],
            warehouseId: wh.id,
            itemsCount: qty,
            totalAmount,
            slaDeadline: `${slaHours}h remaining`,
            slaDueAt: new Date(Date.now() + slaHours * 3600_000),
            priority,
            status: 'NEW',
          });
          await tx.insert(salesOrderLines).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            orderId,
            sku: rec['sku'],
            name: rec['productname'] || rec['sku'],
            qty,
            allocated: 0,
            price: Math.max(0, price),
          });
          await tx.insert(orderTimeline).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            orderId,
            eventType: 'ORDER_IMPORTED',
            message: `Imported via CSV (${rec['channel'] || 'Direct'})`,
            actor: auth.email,
          });
        });
        importedCount++;
      } catch (rowErr) {
        failedRows.push({ row: i + 1, reason: rowErr instanceof Error ? rowErr.message : 'Insert failed' });
      }
    }

    res.status(201).json(ok({ importedCount, failedRows }, `Imported ${importedCount} orders from CSV`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/:id/allocate
ordersRouter.post('/:id/allocate', requirePermission(Permissions.OMS_ORDER_CREATE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [existing] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!existing) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, existing.warehouseId);

    const result = await allocateSingleOrder(auth.tenantId, req.params.id, auth.email);

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.OMS_ORDERS,
      partitionKey: result.order.orderNumber,
      eventType: result.fullyAllocated ? 'oms.order.allocated' : 'oms.order.exception',
      sourceModule: 'OMS',
      actor: auth.email,
      summary: result.fullyAllocated
        ? `Order ${result.order.orderNumber} allocated at ${result.order.warehouseId}`
        : `Order ${result.order.orderNumber} moved to EXCEPTION: ${result.shortages.join(', ')}`,
      payload: { orderId: result.order.id, status: result.order.status, shortages: result.shortages },
    });

    const [hydrated] = await hydrateOrders(auth.tenantId, [result.order]);
    res.json(ok(hydrated, result.fullyAllocated ? 'Order allocated' : 'Order placed in exception'));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/bulk-allocate
ordersRouter.post('/bulk-allocate', requirePermission(Permissions.OMS_ORDER_CREATE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const orderIds: string[] = Array.isArray(req.body?.orderIds) ? req.body.orderIds : [];
    const results = [];
    for (const id of orderIds) {
      try {
        const r = await allocateSingleOrder(auth.tenantId, id, auth.email);
        results.push({ id, orderNumber: r.order.orderNumber, status: r.order.status });
      } catch (e) {
        results.push({ id, status: 'FAILED', error: e instanceof Error ? e.message : 'Allocation failed' });
      }
    }
    res.json(ok({ processed: results.length, results }));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/:id/split (DOM split -> child order "<parent>-S2", allocates both atomically)
ordersRouter.post('/:id/split', requirePermission(Permissions.OMS_ORDER_SPLIT), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const targetInput = String(req.body?.targetWarehouse || req.body?.targetWarehouseId || '').trim();
    if (!targetInput) {
      throw new AppError('VALIDATION_ERROR', 'targetWarehouse is required', [], { targetWarehouse: 'Required' }, 400);
    }

    const targetWh = await resolveWarehouseId(auth.tenantId, targetInput);
    const [parent] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!parent) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, parent.warehouseId);

    const parentLines = await db
      .select()
      .from(salesOrderLines)
      .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, parent.id)));

    const existingChildren = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.parentOrderNumber, parent.orderNumber)));

    const splitIdx = existingChildren.length + 2;
    const childOrderNumber = `${parent.orderNumber}-S${splitIdx}`;
    const childId = crypto.randomUUID();
    const requestedSplits: Array<{ sku: string; qty: number }> = Array.isArray(req.body?.splitLines)
      ? req.body.splitLines
      : parentLines.map((l) => ({ sku: l.sku, qty: Math.max(1, Math.ceil(l.qty / 2)) }));

    const childOrder = await db.transaction(async (tx) => {
      let childItems = 0;
      let childTotal = 0;
      let parentItems = 0;
      let parentTotal = 0;

      const [child] = await tx
        .insert(salesOrders)
        .values({
          id: childId,
          tenantId: auth.tenantId,
          orderNumber: childOrderNumber,
          channel: parent.channel,
          customer: parent.customer,
          warehouseId: targetWh.id,
          itemsCount: 0,
          totalAmount: 0,
          slaDeadline: parent.slaDeadline,
          slaDueAt: parent.slaDueAt,
          priority: parent.priority,
          status: 'NEW',
          parentOrderNumber: parent.orderNumber,
          splitLabel: `Split #${splitIdx}`,
        })
        .returning();

      for (const line of parentLines) {
        const splitSpec = requestedSplits.find((s) => s.sku === line.sku);
        const moveQty = splitSpec ? Math.min(Math.max(0, Number(splitSpec.qty)), line.qty) : 0;
        const remainQty = line.qty - moveQty;

        if (moveQty > 0) {
          await tx.insert(salesOrderLines).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            orderId: childId,
            sku: line.sku,
            name: line.name,
            qty: moveQty,
            allocated: 0,
            price: line.price,
          });
          childItems += moveQty;
          childTotal += moveQty * line.price;
        }

        if (remainQty > 0) {
          await tx
            .update(salesOrderLines)
            .set({ qty: remainQty, allocated: Math.min(line.allocated, remainQty) })
            .where(eq(salesOrderLines.id, line.id));
          parentItems += remainQty;
          parentTotal += remainQty * line.price;
        } else if (moveQty > 0) {
          await tx.delete(salesOrderLines).where(eq(salesOrderLines.id, line.id));
        }
      }

      await tx
        .update(salesOrders)
        .set({
          itemsCount: parentItems,
          totalAmount: Number(parentTotal.toFixed(2)),
          version: parent.version + 1,
          updatedAt: new Date(),
        })
        .where(eq(salesOrders.id, parent.id));

      const [finalChild] = await tx
        .update(salesOrders)
        .set({
          itemsCount: childItems,
          totalAmount: Number(childTotal.toFixed(2)),
        })
        .where(eq(salesOrders.id, childId))
        .returning();

      await tx.insert(orderTimeline).values([
        {
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          orderId: parent.id,
          eventType: 'ORDER_SPLIT',
          message: `DOM Split created child order ${childOrderNumber} routed to ${targetWh.name}`,
          actor: auth.email,
        },
        {
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          orderId: childId,
          eventType: 'ORDER_SPLIT_CHILD',
          message: `Split #${splitIdx} from ${parent.orderNumber} assigned to ${targetWh.name}`,
          actor: auth.email,
        },
      ]);

      return finalChild;
    });

    // Attempt atomic allocation on child (and re-allocate parent if remaining lines exist)
    const childAlloc = await allocateSingleOrder(auth.tenantId, childOrder.id, auth.email);
    const parentFreshLines = await db
      .select()
      .from(salesOrderLines)
      .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, parent.id)));
    if (parentFreshLines.length > 0) {
      await allocateSingleOrder(auth.tenantId, parent.id, auth.email);
    }

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.OMS_ORDERS,
      partitionKey: parent.orderNumber,
      eventType: 'oms.order.split',
      sourceModule: 'OMS',
      actor: auth.email,
      summary: `Order ${parent.orderNumber} split -> ${childOrderNumber} at ${targetWh.name}`,
      payload: { parentOrderId: parent.id, childOrderId: childOrder.id, childOrderNumber, targetWarehouse: targetWh.id },
    });

    const [updatedParent] = await db.select().from(salesOrders).where(eq(salesOrders.id, parent.id)).limit(1);
    const [hydratedParent, hydratedChild] = await hydrateOrders(auth.tenantId, [updatedParent, childAlloc.order]);
    res.status(201).json(ok({ parent: hydratedParent, child: hydratedChild }, `Split order ${childOrderNumber} created`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/:id/reroute (releases existing reservation, updates warehouse, allocates)
ordersRouter.post('/:id/reroute', requirePermission(Permissions.OMS_ORDER_SPLIT), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const targetInput = String(req.body?.targetWarehouse || req.body?.targetWarehouseId || '').trim();
    if (!targetInput) {
      throw new AppError('VALIDATION_ERROR', 'targetWarehouse is required', [], { targetWarehouse: 'Required' }, 400);
    }

    const targetWh = await resolveWarehouseId(auth.tenantId, targetInput);
    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!order) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, order.warehouseId);

    // Release existing reservations at old warehouse
    await db.transaction(async (tx) => {
      const lines = await tx
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));

      for (const line of lines) {
        if (line.allocated > 0) {
          const [bal] = await tx
            .select()
            .from(inventoryBalances)
            .where(
              and(
                eq(inventoryBalances.tenantId, auth.tenantId),
                eq(inventoryBalances.warehouseId, order.warehouseId),
                eq(inventoryBalances.sku, line.sku),
              ),
            )
            .limit(1);
          if (bal) {
            const nextReserved = Math.max(0, bal.reserved - line.allocated);
            const nextAvailable = bal.onHand - nextReserved;
            await tx
              .update(inventoryBalances)
              .set({
                reserved: nextReserved,
                available: nextAvailable,
                status: nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
                version: bal.version + 1,
                updatedAt: new Date(),
              })
              .where(eq(inventoryBalances.id, bal.id));
          }
          await tx.update(salesOrderLines).set({ allocated: 0 }).where(eq(salesOrderLines.id, line.id));
        }
      }

      await tx
        .update(salesOrders)
        .set({
          warehouseId: targetWh.id,
          status: 'NEW',
          exceptionReason: null,
          version: order.version + 1,
          updatedAt: new Date(),
        })
        .where(eq(salesOrders.id, order.id));

      await tx.insert(orderTimeline).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        orderId: order.id,
        eventType: 'ORDER_REROUTED',
        message: `Rerouted from ${order.warehouseId} to ${targetWh.name}`,
        actor: auth.email,
      });
    });

    const allocated = await allocateSingleOrder(auth.tenantId, order.id, auth.email);
    const [hydrated] = await hydrateOrders(auth.tenantId, [allocated.order]);
    res.json(ok(hydrated, `Order rerouted to ${targetWh.name}`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/:id/ship (permission: TMS.DISPATCH)
ordersRouter.post('/:id/ship', requirePermission(Permissions.TMS_DISPATCH), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const carrier = String(req.body?.carrier || 'FedEx Express').trim();
    const service = String(req.body?.service || 'Priority Overnight').trim();
    const weightKg = Math.max(0.5, Number(req.body?.weightKg || 2.4));
    const boxType = String(req.body?.boxType || (weightKg <= 2.5 ? 'Small Box (SM)' : weightKg <= 10 ? 'Medium Carton (MD)' : 'Large Carton (LG)'));

    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!order) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, order.warehouseId);

    if (['SHIPPED', 'DELIVERED', 'CANCELLED'].includes(order.status)) {
      throw new AppError('INVALID_STATE_TRANSITION', `Order is already ${order.status}`, [], undefined, 409);
    }

    const awb = `AWB-${carrier.slice(0, 3).toUpperCase()}-${Date.now().toString().slice(-7)}`;
    const manifest = `MAN-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-${order.warehouseId.slice(-4).toUpperCase()}`;

    const result = await db.transaction(async (tx) => {
      const lines = await tx
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));

      for (const line of lines) {
        const [bal] = await tx
          .select()
          .from(inventoryBalances)
          .where(
            and(
              eq(inventoryBalances.tenantId, auth.tenantId),
              eq(inventoryBalances.warehouseId, order.warehouseId),
              eq(inventoryBalances.sku, line.sku),
            ),
          )
          .limit(1);
        if (bal) {
          const deduct = line.qty;
          const nextOnHand = Math.max(0, bal.onHand - deduct);
          const nextReserved = Math.max(0, bal.reserved - Math.min(bal.reserved, line.allocated || deduct));
          const nextAvailable = Math.max(0, nextOnHand - nextReserved);
          await tx
            .update(inventoryBalances)
            .set({
              onHand: nextOnHand,
              reserved: nextReserved,
              available: nextAvailable,
              status: nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
              version: bal.version + 1,
              updatedAt: new Date(),
            })
            .where(eq(inventoryBalances.id, bal.id));

          await tx.insert(stockMovements).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku: line.sku,
            warehouseId: order.warehouseId,
            movementType: 'RF_PACK_SHIP',
            qtyDelta: -deduct,
            referenceType: 'SHIPMENT',
            referenceId: awb,
            reason: `Order dispatched via ${carrier}`,
            actorEmail: auth.email,
          });
        }
      }

      const [updatedOrder] = await tx
        .update(salesOrders)
        .set({
          status: 'SHIPPED',
          awb,
          carrier,
          packedWeightKg: weightKg,
          boxType,
          version: order.version + 1,
          updatedAt: new Date(),
        })
        .where(eq(salesOrders.id, order.id))
        .returning();

      const [shipment] = await tx
        .insert(shipments)
        .values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          awb,
          orderNumber: order.orderNumber,
          carrier,
          service,
          manifest,
          destination: String(req.body?.destination || `${order.customer} Hub`),
          eta: new Date(Date.now() + 2 * 86400_000).toISOString().slice(0, 10),
          cost: Number((8.5 + weightKg * 2.1).toFixed(2)),
          weightKg,
          attempts: 1,
          manifestClosed: false,
          status: 'IN_TRANSIT',
        })
        .returning();

      await tx.insert(orderTimeline).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        orderId: order.id,
        eventType: 'ORDER_SHIPPED',
        message: `Shipped via ${carrier} (${service}) — AWB ${awb}, ${boxType}, ${weightKg}kg`,
        actor: auth.email,
      });

      return { updatedOrder, shipment };
    });

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.TMS_LOGISTICS,
      partitionKey: awb,
      eventType: 'tms.shipment.dispatched',
      sourceModule: 'TMS',
      actor: auth.email,
      summary: `Order ${order.orderNumber} dispatched via ${carrier} (AWB ${awb})`,
      payload: { orderId: order.id, awb, carrier, manifest },
    });

    const [hydrated] = await hydrateOrders(auth.tenantId, [result.updatedOrder]);
    res.json(ok({ order: hydrated, shipment: result.shipment }, `Order shipped with AWB ${awb}`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/orders/:id/cancel
ordersRouter.post('/:id/cancel', requirePermission(Permissions.OMS_ORDER_CREATE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const reason = String(req.body?.reason || 'Cancelled by operator').trim();

    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.id, req.params.id), eq(salesOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!order) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, order.warehouseId);

    if (order.status === 'SHIPPED' || order.status === 'DELIVERED') {
      throw new AppError(
        'INVALID_STATE_TRANSITION',
        `Cannot cancel order ${order.orderNumber} once ${order.status}`,
        [],
        undefined,
        409,
      );
    }

    const updated = await db.transaction(async (tx) => {
      const lines = await tx
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));

      for (const line of lines) {
        if (line.allocated > 0) {
          const [bal] = await tx
            .select()
            .from(inventoryBalances)
            .where(
              and(
                eq(inventoryBalances.tenantId, auth.tenantId),
                eq(inventoryBalances.warehouseId, order.warehouseId),
                eq(inventoryBalances.sku, line.sku),
              ),
            )
            .limit(1);
          if (bal) {
            const nextReserved = Math.max(0, bal.reserved - line.allocated);
            const nextAvailable = bal.onHand - nextReserved;
            await tx
              .update(inventoryBalances)
              .set({
                reserved: nextReserved,
                available: nextAvailable,
                status: nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
                version: bal.version + 1,
                updatedAt: new Date(),
              })
              .where(eq(inventoryBalances.id, bal.id));
          }
          await tx.update(salesOrderLines).set({ allocated: 0 }).where(eq(salesOrderLines.id, line.id));
        }
      }

      const [ord] = await tx
        .update(salesOrders)
        .set({
          status: 'CANCELLED',
          exceptionReason: reason,
          version: order.version + 1,
          updatedAt: new Date(),
        })
        .where(eq(salesOrders.id, order.id))
        .returning();

      await tx.insert(orderTimeline).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        orderId: order.id,
        eventType: 'ORDER_CANCELLED',
        message: `Order cancelled: ${reason}`,
        actor: auth.email,
      });

      return ord;
    });

    const [hydrated] = await hydrateOrders(auth.tenantId, [updated]);
    res.json(ok(hydrated, `Order ${order.orderNumber} cancelled`));
  } catch (err) {
    next(err);
  }
});
