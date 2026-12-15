import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  customers,
  inventoryBalances,
  products,
  returnsTable,
  salesOrderLines,
  salesOrders,
  stockMovements,
  storeOpsTasks,
  warehouses,
} from '../db/schema.js';
import { assertWarehouseScope, requireAuth, requireModule } from '../middleware/auth.js';
import { eventBus } from '../services/eventBus.js';
import { AppError, KafkaTopics, Modules, csvCell, ok } from '../types/api.js';

export const catalogRouter = Router();
export const customersRouter = Router();
export const storeOpsRouter = Router();
export const returnsRouter = Router();

// ---------- PIM PRODUCT CATALOG (/api/v1/catalog/products AND /api/v1/products) [Module: PIM] ----------

catalogRouter.use(requireAuth, requireModule(Modules.PIM));

function computeCompletenessPct(p: {
  sku?: string;
  name?: string;
  category?: string;
  brand?: string;
  unitPrice?: number;
  channels?: string[];
}): number {
  let score = 0;
  if (p.sku) score += 20;
  if (p.name) score += 20;
  if (p.category) score += 15;
  if (p.brand) score += 15;
  if (typeof p.unitPrice === 'number' && p.unitPrice > 0) score += 15;
  if (Array.isArray(p.channels) && p.channels.length > 0) score += 15;
  return score;
}

catalogRouter.get('/', async (req, res, next) => {
  try {
    const search = String(req.query['search'] || '').trim().toLowerCase();
    const status = String(req.query['status'] || '').toUpperCase();
    const channel = String(req.query['channel'] || '').trim().toLowerCase();

    let rows = await db
      .select()
      .from(products)
      .where(eq(products.tenantId, req.auth!.tenantId))
      .orderBy(desc(products.createdAt));

    if (status && status !== 'ALL') rows = rows.filter((p) => p.status === status);
    if (channel && channel !== 'all') rows = rows.filter((p) => p.channels.some((c) => c.toLowerCase() === channel));
    if (search) {
      rows = rows.filter(
        (p) =>
          p.sku.toLowerCase().includes(search) ||
          p.name.toLowerCase().includes(search) ||
          p.brand.toLowerCase().includes(search),
      );
    }

    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

catalogRouter.get('/export-csv', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(products)
      .where(eq(products.tenantId, req.auth!.tenantId))
      .orderBy(desc(products.createdAt))
      .limit(5000);

    const header = 'sku,name,category,brand,unitPrice,completenessPct,channels,lastSynced,status';
    const csvLines = rows.map((p) =>
      [
        csvCell(p.sku),
        csvCell(p.name),
        csvCell(p.category),
        csvCell(p.brand),
        csvCell(p.unitPrice),
        csvCell(p.completenessPct),
        csvCell(p.channels.join('|')),
        csvCell(p.lastSynced ?? ''),
        csvCell(p.status),
      ].join(','),
    );
    res.setHeader('Content-Type', 'text/csv; charset=utf-8');
    res.setHeader('Content-Disposition', 'attachment; filename="nexus-catalog-products.csv"');
    res.send([header, ...csvLines].join('\n'));
  } catch (err) {
    next(err);
  }
});

catalogRouter.get('/:id', async (req, res, next) => {
  try {
    const [row] = await db
      .select()
      .from(products)
      .where(and(eq(products.id, req.params.id), eq(products.tenantId, req.auth!.tenantId)))
      .limit(1);
    if (!row) throw new AppError('RESOURCE_NOT_FOUND', 'Product not found', [], undefined, 404);
    res.json(ok(row));
  } catch (err) {
    next(err);
  }
});

catalogRouter.post('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const sku = String(body.sku || '').trim();
    const name = String(body.name || '').trim();
    if (!sku || !name) {
      throw new AppError('VALIDATION_ERROR', 'sku and name are required', [], undefined, 400);
    }

    const existing = await db
      .select()
      .from(products)
      .where(and(eq(products.tenantId, auth.tenantId), eq(products.sku, sku)))
      .limit(1);
    if (existing.length > 0) {
      throw new AppError('DUPLICATE_SKU', `Product SKU '${sku}' already exists`, [], undefined, 409);
    }

    const channels: string[] = Array.isArray(body.channels) ? body.channels : ['Shopify', 'Amazon'];
    const category = String(body.category || 'General');
    const brand = String(body.brand || 'Nexus');
    const unitPrice = Number(body.unitPrice || 0);
    const completenessPct = computeCompletenessPct({ sku, name, category, brand, unitPrice, channels });

    const [created] = await db
      .insert(products)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        sku,
        name,
        category,
        brand,
        unitPrice,
        completenessPct,
        channels,
        lastSynced: new Date(),
        status: body.status === 'DRAFT' ? 'DRAFT' : 'PUBLISHED',
      })
      .returning();

    res.status(201).json(ok(created, `Product ${sku} created`));
  } catch (err) {
    next(err);
  }
});

catalogRouter.put('/:id', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [existing] = await db
      .select()
      .from(products)
      .where(and(eq(products.id, req.params.id), eq(products.tenantId, auth.tenantId)))
      .limit(1);
    if (!existing) throw new AppError('RESOURCE_NOT_FOUND', 'Product not found', [], undefined, 404);

    const body = req.body ?? {};
    const name = typeof body.name === 'string' ? body.name.trim() : existing.name;
    const category = typeof body.category === 'string' ? body.category.trim() : existing.category;
    const brand = typeof body.brand === 'string' ? body.brand.trim() : existing.brand;
    const unitPrice = typeof body.unitPrice === 'number' ? body.unitPrice : existing.unitPrice;
    const channels = Array.isArray(body.channels) ? body.channels : existing.channels;
    const status = ['PUBLISHED', 'DRAFT'].includes(body.status) ? body.status : existing.status;
    const completenessPct = computeCompletenessPct({
      sku: existing.sku,
      name,
      category,
      brand,
      unitPrice,
      channels,
    });

    const [updated] = await db
      .update(products)
      .set({ name, category, brand, unitPrice, channels, status, completenessPct })
      .where(eq(products.id, existing.id))
      .returning();

    res.json(ok(updated, `Product ${existing.sku} updated`));
  } catch (err) {
    next(err);
  }
});

catalogRouter.post('/:id/syndicate', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [prod] = await db
      .select()
      .from(products)
      .where(and(eq(products.id, req.params.id), eq(products.tenantId, auth.tenantId)))
      .limit(1);
    if (!prod) throw new AppError('RESOURCE_NOT_FOUND', 'Product not found', [], undefined, 404);

    const targetChannels = Array.isArray(req.body?.channels) && req.body.channels.length > 0 ? req.body.channels : prod.channels;
    const now = new Date();

    const [updated] = await db
      .update(products)
      .set({ lastSynced: now, channels: targetChannels, status: 'PUBLISHED' })
      .where(eq(products.id, prod.id))
      .returning();

    for (const ch of targetChannels) {
      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.PIM_SYNDICATION,
        partitionKey: prod.sku,
        eventType: 'pim.product.syndicated',
        sourceModule: 'PIM',
        actor: auth.email,
        summary: `Syndicated ${prod.sku} (${prod.name}) to ${ch}`,
        payload: { productId: prod.id, sku: prod.sku, channel: ch, unitPrice: prod.unitPrice },
      });
    }

    res.json(ok(updated, `Product ${prod.sku} syndicated to ${targetChannels.length} channels`));
  } catch (err) {
    next(err);
  }
});

// ---------- CUSTOMERS (/api/v1/customers) [Module: OMS] ----------

customersRouter.use(requireAuth, requireModule(Modules.OMS));

customersRouter.get('/', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(customers)
      .where(eq(customers.tenantId, req.auth!.tenantId))
      .orderBy(desc(customers.createdAt));
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

customersRouter.post('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const code = String(body.code || `CUST-${Date.now().toString().slice(-4)}`).trim().toUpperCase();
    const name = String(body.name || '').trim();
    if (!name) throw new AppError('VALIDATION_ERROR', 'Customer name is required', [], undefined, 400);

    const [created] = await db
      .insert(customers)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        code,
        name,
        segment: String(body.segment || 'B2B Enterprise'),
        tier: String(body.tier || 'Platinum'),
        ordersYtd: Number(body.ordersYtd || 0),
        creditLimit: Number(body.creditLimit || 100000),
        creditUsed: Number(body.creditUsed || 0),
        status: 'ACTIVE',
      })
      .returning();

    res.status(201).json(ok(created, `Customer ${name} created`));
  } catch (err) {
    next(err);
  }
});

customersRouter.patch('/:id', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const updates: Partial<typeof customers.$inferInsert> = {};
    if (typeof body.name === 'string') updates.name = body.name.trim();
    if (typeof body.segment === 'string') updates.segment = body.segment.trim();
    if (typeof body.tier === 'string') updates.tier = body.tier.trim();
    if (typeof body.creditLimit === 'number') updates.creditLimit = body.creditLimit;
    if (typeof body.creditUsed === 'number') updates.creditUsed = body.creditUsed;
    if (['ACTIVE', 'PENDING'].includes(body.status)) updates.status = body.status;

    const [updated] = await db
      .update(customers)
      .set(updates)
      .where(and(eq(customers.id, req.params.id), eq(customers.tenantId, auth.tenantId)))
      .returning();
    if (!updated) throw new AppError('RESOURCE_NOT_FOUND', 'Customer not found', [], undefined, 404);
    res.json(ok(updated, 'Customer updated'));
  } catch (err) {
    next(err);
  }
});

// ---------- OMNICHANNEL STORE OPS (/api/v1/store-ops/*) [Module: OMS] ----------

storeOpsRouter.use(requireAuth, requireModule(Modules.OMS));

const STORE_OPS_NEXT: Record<string, string> = {
  PENDING: 'PICKING',
  PICKING: 'READY',
  READY: 'COMPLETED',
};

storeOpsRouter.get('/tasks', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(storeOpsTasks)
      .where(eq(storeOpsTasks.tenantId, req.auth!.tenantId))
      .orderBy(desc(storeOpsTasks.createdAt));
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

storeOpsRouter.post('/tasks', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const [created] = await db
      .insert(storeOpsTasks)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        ticket: `SOP-${Date.now().toString().slice(-5)}`,
        orderNumber: String(body.orderNumber || `ORD-${Date.now().toString().slice(-4)}`),
        store: String(body.store || 'SoHo Flagship #104'),
        customer: String(body.customer || 'Walk-in Customer'),
        type: String(body.type || 'BOPIS'),
        items: Math.max(1, Number(body.items || 1)),
        slaRemaining: String(body.slaRemaining || '45m'),
        status: 'PENDING',
      })
      .returning();

    res.status(201).json(ok(created, `Store ops task ${created.ticket} created`));
  } catch (err) {
    next(err);
  }
});

storeOpsRouter.patch('/tasks/:id/advance', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [task] = await db
      .select()
      .from(storeOpsTasks)
      .where(and(eq(storeOpsTasks.id, req.params.id), eq(storeOpsTasks.tenantId, auth.tenantId)))
      .limit(1);
    if (!task) throw new AppError('RESOURCE_NOT_FOUND', 'Store ops task not found', [], undefined, 404);

    const nextStatus = STORE_OPS_NEXT[task.status];
    if (!nextStatus) {
      throw new AppError('INVALID_STATE_TRANSITION', `Store ops task ${task.ticket} is already COMPLETED`, [], undefined, 409);
    }

    const [updated] = await db
      .update(storeOpsTasks)
      .set({ status: nextStatus })
      .where(eq(storeOpsTasks.id, task.id))
      .returning();

    res.json(ok(updated, `Store ops task ${task.ticket} moved to ${nextStatus}`));
  } catch (err) {
    next(err);
  }
});

// ---------- RETURNS / RMA (/api/v1/returns) [Module: RETURNS] ----------

returnsRouter.use(requireAuth, requireModule(Modules.RETURNS));

returnsRouter.get('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const qcStatus = String(req.query['qcStatus'] || '').toUpperCase();
    const status = String(req.query['status'] || '').toUpperCase();
    const search = String(req.query['search'] || '').trim().toLowerCase();

    const [whRows, rows] = await Promise.all([
      db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId)),
      db.select().from(returnsTable).where(eq(returnsTable.tenantId, auth.tenantId)).orderBy(desc(returnsTable.createdAt)),
    ]);

    const whMap = new Map(whRows.map((w) => [w.id, w.name]));
    let mapped = rows.map((r) => ({ ...r, warehouse: whMap.get(r.warehouseId) ?? r.warehouseId }));
    if (qcStatus && qcStatus !== 'ALL') mapped = mapped.filter((r) => r.qcStatus === qcStatus);
    if (status && status !== 'ALL') mapped = mapped.filter((r) => r.status === status);
    if (search) {
      mapped = mapped.filter(
        (r) =>
          r.rmaNumber.toLowerCase().includes(search) ||
          r.orderNumber.toLowerCase().includes(search) ||
          r.sku.toLowerCase().includes(search),
      );
    }

    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

returnsRouter.post('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const orderNumber = String(body.orderNumber || '').trim();
    const sku = String(body.sku || '').trim();
    const qty = Number.parseInt(String(body.qty || '1'), 10);
    const refundAmount = Number(body.refundAmount || 0);
    const reason = String(body.reason || 'Customer Return').trim();

    if (!orderNumber || !sku || qty <= 0) {
      throw new AppError('VALIDATION_ERROR', 'orderNumber, sku, and positive qty are required', [], undefined, 400);
    }

    // Validate qty <= remaining returnable qty if order exists
    const [order] = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.orderNumber, orderNumber)))
      .limit(1);

    if (order) {
      const [line] = await db
        .select()
        .from(salesOrderLines)
        .where(
          and(
            eq(salesOrderLines.tenantId, auth.tenantId),
            eq(salesOrderLines.orderId, order.id),
            eq(salesOrderLines.sku, sku),
          ),
        )
        .limit(1);
      if (line) {
        const priorRmas = await db
          .select()
          .from(returnsTable)
          .where(
            and(
              eq(returnsTable.tenantId, auth.tenantId),
              eq(returnsTable.orderNumber, orderNumber),
              eq(returnsTable.sku, sku),
            ),
          );
        const alreadyReturned = priorRmas.reduce((s, r) => s + r.qty, 0);
        if (alreadyReturned + qty > line.qty) {
          throw new AppError(
            'RMA_QTY_EXCEEDS_ORDER',
            `Requested RMA qty (${qty}) plus prior returns (${alreadyReturned}) exceeds ordered qty (${line.qty})`,
            [`ordered: ${line.qty}`, `alreadyReturned: ${alreadyReturned}`, `requested: ${qty}`],
            undefined,
            422,
          );
        }
      }
    }

    const whRows = await db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId));
    const whInput = String(body.warehouse || body.warehouseId || order?.warehouseId || '').trim();
    const wh = whRows.find(
      (w) => w.id.toLowerCase() === whInput.toLowerCase() || w.name.toLowerCase() === whInput.toLowerCase(),
    );
    const warehouseId = wh?.id || whInput || whRows[0]?.id || 'wh-newark-02';
    await assertWarehouseScope(auth, warehouseId);

    const [created] = await db
      .insert(returnsTable)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        rmaNumber: `RMA-${Date.now().toString().slice(-6)}`,
        orderNumber,
        sku,
        warehouseId,
        reason,
        qty,
        refundAmount,
        qcStatus: 'PENDING',
        status: 'REQUESTED',
      })
      .returning();

    res.status(201).json(ok({ ...created, warehouse: wh?.name ?? warehouseId }, `RMA ${created.rmaNumber} created`));
  } catch (err) {
    next(err);
  }
});

returnsRouter.post('/:id/qc', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const decision = String(req.body?.decision || req.body?.qcStatus || '').toUpperCase();
    if (decision !== 'PASSED' && decision !== 'FAILED') {
      throw new AppError('VALIDATION_ERROR', 'decision must be PASSED or FAILED', [], { decision: 'PASSED or FAILED' }, 400);
    }

    const [rma] = await db
      .select()
      .from(returnsTable)
      .where(and(eq(returnsTable.id, req.params.id), eq(returnsTable.tenantId, auth.tenantId)))
      .limit(1);
    if (!rma) throw new AppError('RESOURCE_NOT_FOUND', 'RMA record not found', [], undefined, 404);
    await assertWarehouseScope(auth, rma.warehouseId);

    if (rma.qcStatus !== 'PENDING') {
      throw new AppError('INVALID_STATE_TRANSITION', `RMA ${rma.rmaNumber} QC is already ${rma.qcStatus}`, [], undefined, 409);
    }

    const nextStatus = decision === 'PASSED' ? 'RESTOCKED' : 'QUARANTINED';

    const updated = await db.transaction(async (tx) => {
      const [row] = await tx
        .update(returnsTable)
        .set({ qcStatus: decision, status: nextStatus })
        .where(eq(returnsTable.id, rma.id))
        .returning();

      if (decision === 'PASSED') {
        const [bal] = await tx
          .select()
          .from(inventoryBalances)
          .where(
            and(
              eq(inventoryBalances.tenantId, auth.tenantId),
              eq(inventoryBalances.warehouseId, rma.warehouseId),
              eq(inventoryBalances.sku, rma.sku),
            ),
          )
          .limit(1);

        if (bal) {
          const nextOnHand = bal.onHand + rma.qty;
          const nextAvail = nextOnHand - bal.reserved;
          await tx
            .update(inventoryBalances)
            .set({
              onHand: nextOnHand,
              available: nextAvail,
              status: nextAvail === 0 ? 'OUT_OF_STOCK' : nextAvail <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
              version: bal.version + 1,
              updatedAt: new Date(),
            })
            .where(eq(inventoryBalances.id, bal.id));
        }

        await tx.insert(stockMovements).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          sku: rma.sku,
          warehouseId: rma.warehouseId,
          movementType: 'RMA_RESTOCK',
          qtyDelta: rma.qty,
          referenceType: 'RMA',
          referenceId: rma.rmaNumber,
          reason: `RMA QC Passed restock (${rma.rmaNumber})`,
          actorEmail: auth.email,
        });
      }

      return row;
    });

    if (decision === 'PASSED') {
      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.RETURNS_RMA,
        partitionKey: rma.rmaNumber,
        eventType: 'rma.restocked',
        sourceModule: 'RMA',
        actor: auth.email,
        summary: `RMA ${rma.rmaNumber} passed QC and restocked +${rma.qty} x ${rma.sku} at ${rma.warehouseId}`,
        payload: { rmaId: rma.id, sku: rma.sku, warehouseId: rma.warehouseId, qty: rma.qty },
      });
    }

    res.json(
      ok(
        updated,
        decision === 'PASSED'
          ? `RMA ${rma.rmaNumber} passed QC and restocked to sellable ATP`
          : `RMA ${rma.rmaNumber} failed QC and moved to QUARANTINED`,
      ),
    );
  } catch (err) {
    next(err);
  }
});
