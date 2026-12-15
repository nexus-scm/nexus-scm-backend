import crypto from 'node:crypto';
import { Router } from 'express';
import { and, asc, desc, eq, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  cycleCountTasks,
  inventoryBalances,
  lotBatches,
  notifications,
  productBundles,
  purchaseOrders,
  stockMovements,
  warehouses,
} from '../db/schema.js';
import {
  assertWarehouseScope,
  requireAuth,
  requireModule,
  requirePermission,
  resolveScopedWarehouseIds,
} from '../middleware/auth.js';
import { cache, idempotencyMiddleware } from '../services/cache.js';
import { eventBus } from '../services/eventBus.js';
import { AppError, KafkaTopics, Modules, Permissions, ok, paginate } from '../types/api.js';

export const inventoryRouter = Router();

inventoryRouter.use(requireAuth, requireModule(Modules.IMS));

async function resolveWarehouseMap(tenantId: string) {
  const whRows = await db.select().from(warehouses).where(eq(warehouses.tenantId, tenantId));
  return {
    byId: new Map(whRows.map((w) => [w.id, w.name])),
    resolve: (input: string) => {
      const clean = input.trim().toLowerCase();
      const hit = whRows.find(
        (w) => w.id.toLowerCase() === clean || w.name.toLowerCase() === clean || w.code.toLowerCase() === clean,
      );
      return hit ? { id: hit.id, name: hit.name } : { id: input.trim(), name: input.trim() };
    },
  };
}

// GET /api/v1/inventory?tab=ALL|LOW&warehouse=&search=
inventoryRouter.get('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const tab = String(req.query['tab'] || 'ALL').toUpperCase();
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const search = String(req.query['search'] || '').trim().toLowerCase();

    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouseMap(auth.tenantId),
      db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId)),
    ]);

    let mapped = rows.map((r) => ({
      ...r,
      warehouse: whHelper.byId.get(r.warehouseId) ?? r.warehouseId,
      available: r.onHand - r.reserved,
    }));

    if (scopedWhIds) {
      mapped = mapped.filter((r) => scopedWhIds.includes(r.warehouseId));
    }
    if (tab === 'LOW') {
      mapped = mapped.filter((r) => r.status === 'LOW_STOCK' || r.status === 'OUT_OF_STOCK');
    }
    if (warehouseFilter && warehouseFilter !== 'all') {
      mapped = mapped.filter(
        (r) =>
          r.warehouseId.toLowerCase() === warehouseFilter ||
          r.warehouse.toLowerCase().includes(warehouseFilter),
      );
    }
    if (search) {
      mapped = mapped.filter(
        (r) =>
          r.sku.toLowerCase().includes(search) ||
          r.name.toLowerCase().includes(search) ||
          r.binLocation.toLowerCase().includes(search),
      );
    }

    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/import-csv (headers: sku,name,warehouse,binLocation,onHand,reorderPoint,unitCost,batch,expiryDate)
inventoryRouter.post('/import-csv', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const rawCsv = typeof req.body === 'string' ? req.body : String(req.body?.csv || '');
    if (!rawCsv.trim()) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV payload is empty', [], undefined, 400);
    }
    const lines = rawCsv.trim().split(/\r?\n/);
    if (lines.length < 2) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV must include header and at least one row', [], undefined, 400);
    }
    if (lines.length - 1 > 5000) {
      throw new AppError('INVALID_CSV_FORMAT', 'CSV exceeds maximum limit of 5,000 rows', [], undefined, 400);
    }

    const headers = lines[0].split(',').map((h) => h.trim().toLowerCase());
    const whHelper = await resolveWarehouseMap(auth.tenantId);
    let importedCount = 0;
    const failedRows: Array<{ row: number; reason: string }> = [];

    for (let i = 1; i < lines.length; i++) {
      const cols = lines[i].split(',').map((c) => c.trim().replace(/^"|"$/g, ''));
      const rec: Record<string, string> = {};
      headers.forEach((h, idx) => {
        rec[h] = cols[idx] ?? '';
      });

      const sku = rec['sku'];
      const onHand = Number.parseInt(rec['onhand'] || '0', 10);
      const reorderPoint = Number.parseInt(rec['reorderpoint'] || '20', 10);
      const unitCost = Number.parseFloat(rec['unitcost'] || '25');
      if (!sku || !Number.isFinite(onHand) || onHand < 0) {
        failedRows.push({ row: i + 1, reason: 'Invalid sku or negative onHand' });
        continue;
      }

      try {
        const wh = whHelper.resolve(rec['warehouse'] || 'wh-newark-02');
        await assertWarehouseScope(auth, wh.id);
        const status = onHand === 0 ? 'OUT_OF_STOCK' : onHand <= reorderPoint ? 'LOW_STOCK' : 'IN_STOCK';

        const [existing] = await db
          .select()
          .from(inventoryBalances)
          .where(
            and(
              eq(inventoryBalances.tenantId, auth.tenantId),
              eq(inventoryBalances.warehouseId, wh.id),
              eq(inventoryBalances.sku, sku),
            ),
          )
          .limit(1);

        if (existing) {
          const nextOnHand = existing.onHand + onHand;
          const nextAvailable = nextOnHand - existing.reserved;
          await db
            .update(inventoryBalances)
            .set({
              onHand: nextOnHand,
              available: nextAvailable,
              reorderPoint,
              unitCost,
              status: nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
              version: existing.version + 1,
              updatedAt: new Date(),
            })
            .where(eq(inventoryBalances.id, existing.id));
        } else {
          await db.insert(inventoryBalances).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku,
            name: rec['name'] || sku,
            warehouseId: wh.id,
            batch: rec['batch'] || `BATCH-${Date.now().toString().slice(-4)}`,
            binLocation: rec['binlocation'] || 'A-01-01',
            abcClass: 'A',
            onHand,
            reserved: 0,
            available: onHand,
            reorderPoint,
            unitCost,
            expiryDate: rec['expirydate'] || null,
            lastCycleCount: new Date().toISOString().slice(0, 10),
            status,
          });
        }
        importedCount++;
      } catch (err) {
        failedRows.push({ row: i + 1, reason: err instanceof Error ? err.message : 'Row failed' });
      }
    }

    res.status(201).json(ok({ importedCount, failedRows }, `Imported ${importedCount} inventory records`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/:id/adjust (permission: IMS.INVENTORY.ADJUST; blocks onHand < reserved -> 422 NEGATIVE_AVAILABLE_STOCK)
inventoryRouter.post('/:id/adjust', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const delta = Number(req.body?.delta);
    const reason = String(req.body?.reason || 'Manual cycle adjustment').trim();

    if (!Number.isFinite(delta) || delta === 0) {
      throw new AppError('VALIDATION_ERROR', 'Non-zero numeric delta is required', [], { delta: 'Must be non-zero' }, 400);
    }

    const updated = await db.transaction(async (tx) => {
      const [bal] = await tx
        .select()
        .from(inventoryBalances)
        .where(and(eq(inventoryBalances.id, req.params.id), eq(inventoryBalances.tenantId, auth.tenantId)))
        .limit(1);

      if (!bal) {
        throw new AppError('RESOURCE_NOT_FOUND', 'Inventory record not found', [], undefined, 404);
      }
      await assertWarehouseScope(auth, bal.warehouseId);

      const nextOnHand = bal.onHand + delta;
      if (nextOnHand < bal.reserved || nextOnHand < 0) {
        throw new AppError(
          'NEGATIVE_AVAILABLE_STOCK',
          `Adjustment (${delta}) would drop onHand (${nextOnHand}) below reserved stock (${bal.reserved})`,
          [`onHand: ${bal.onHand}`, `reserved: ${bal.reserved}`, `delta: ${delta}`],
          undefined,
          422,
        );
      }

      const nextAvailable = nextOnHand - bal.reserved;
      const nextStatus =
        nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK';

      const [row] = await tx
        .update(inventoryBalances)
        .set({
          onHand: nextOnHand,
          available: nextAvailable,
          status: nextStatus,
          version: bal.version + 1,
          updatedAt: new Date(),
        })
        .where(and(eq(inventoryBalances.id, bal.id), eq(inventoryBalances.version, bal.version)))
        .returning();

      if (!row) {
        throw new AppError('OPTIMISTIC_LOCK_CONFLICT', 'Concurrent inventory modification detected; retry', [], undefined, 409);
      }

      await tx.insert(stockMovements).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        sku: bal.sku,
        warehouseId: bal.warehouseId,
        movementType: 'CYCLE_ADJUST',
        qtyDelta: delta,
        referenceType: 'ADJUSTMENT',
        referenceId: bal.sku,
        reason,
        actorEmail: auth.email,
      });

      return row;
    });

    cache.setAtpCache(auth.tenantId, updated.sku, updated.warehouseId, updated.available);

    if (updated.available <= updated.reorderPoint) {
      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.IMS_INVENTORY,
        partitionKey: updated.sku,
        eventType: 'ims.inventory.low_stock',
        sourceModule: 'IMS',
        actor: auth.email,
        summary: `Low stock alert: ${updated.sku} at ${updated.warehouseId} (available=${updated.available})`,
        payload: {
          sku: updated.sku,
          warehouseId: updated.warehouseId,
          available: updated.available,
          reorderPoint: updated.reorderPoint,
          unitCost: updated.unitCost,
        },
      });
    }

    res.json(ok(updated, `Adjusted ${updated.sku} by ${delta > 0 ? `+${delta}` : delta}`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/transfer (atomic Inter-DC STO transfer, Idempotency-Key, triggers DOM auto-rebalance)
inventoryRouter.post(
  '/transfer',
  requirePermission(Permissions.IMS_INVENTORY_ADJUST),
  idempotencyMiddleware,
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const sku = String(req.body?.sku || '').trim();
      const fromInput = String(req.body?.fromWarehouse || req.body?.fromWarehouseId || '').trim();
      const toInput = String(req.body?.toWarehouse || req.body?.toWarehouseId || '').trim();
      const qty = Number.parseInt(String(req.body?.qty || '0'), 10);

      if (!sku || !fromInput || !toInput || !Number.isFinite(qty) || qty <= 0) {
        throw new AppError('VALIDATION_ERROR', 'sku, fromWarehouse, toWarehouse, and positive qty are required', [], undefined, 400);
      }

      const whHelper = await resolveWarehouseMap(auth.tenantId);
      const fromWh = whHelper.resolve(fromInput);
      const toWh = whHelper.resolve(toInput);

      if (fromWh.id === toWh.id) {
        throw new AppError('VALIDATION_ERROR', 'Source and destination warehouses must differ', [], undefined, 400);
      }
      await assertWarehouseScope(auth, fromWh.id);

      const stoRef = `STO-${Date.now().toString().slice(-6)}`;

      const result = await db.transaction(async (tx) => {
        const lockedSrc = await tx.execute(
          sql`SELECT id, sku, name, batch, bin_location, abc_class, on_hand, reserved, available, reorder_point, unit_cost, expiry_date, version
              FROM inventory_balances
              WHERE tenant_id = ${auth.tenantId} AND warehouse_id = ${fromWh.id} AND sku = ${sku}
              FOR UPDATE`,
        );
        const src = lockedSrc.rows[0] as
          | {
              id: string;
              sku: string;
              name: string;
              batch: string;
              bin_location: string;
              abc_class: string;
              on_hand: number;
              reserved: number;
              available: number;
              reorder_point: number;
              unit_cost: number;
              expiry_date: string | null;
              version: number;
            }
          | undefined;

        if (!src || src.available < qty) {
          throw new AppError(
            'INSUFFICIENT_INVENTORY',
            `Available stock (${src ? src.available : 0}) at ${fromWh.name} is less than transfer qty (${qty})`,
            [`sku: ${sku}`, `fromWarehouse: ${fromWh.name}`, `available: ${src ? src.available : 0}`, `requested: ${qty}`],
            undefined,
            422,
          );
        }

        const srcNextOnHand = src.on_hand - qty;
        const srcNextAvail = srcNextOnHand - src.reserved;
        const srcStatus =
          srcNextAvail === 0 ? 'OUT_OF_STOCK' : srcNextAvail <= src.reorder_point ? 'LOW_STOCK' : 'IN_STOCK';

        await tx
          .update(inventoryBalances)
          .set({
            onHand: srcNextOnHand,
            available: srcNextAvail,
            status: srcStatus,
            version: src.version + 1,
            updatedAt: new Date(),
          })
          .where(eq(inventoryBalances.id, src.id));

        const [dest] = await tx
          .select()
          .from(inventoryBalances)
          .where(
            and(
              eq(inventoryBalances.tenantId, auth.tenantId),
              eq(inventoryBalances.warehouseId, toWh.id),
              eq(inventoryBalances.sku, sku),
            ),
          )
          .limit(1);

        let destAvail = qty;
        if (dest) {
          const destNextOnHand = dest.onHand + qty;
          destAvail = destNextOnHand - dest.reserved;
          await tx
            .update(inventoryBalances)
            .set({
              onHand: destNextOnHand,
              available: destAvail,
              status: destAvail === 0 ? 'OUT_OF_STOCK' : destAvail <= dest.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
              version: dest.version + 1,
              updatedAt: new Date(),
            })
            .where(eq(inventoryBalances.id, dest.id));
        } else {
          await tx.insert(inventoryBalances).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku: src.sku,
            name: src.name,
            warehouseId: toWh.id,
            batch: src.batch,
            binLocation: 'STG-IN-01',
            abcClass: src.abc_class,
            onHand: qty,
            reserved: 0,
            available: qty,
            reorderPoint: src.reorder_point,
            unitCost: src.unit_cost,
            expiryDate: src.expiry_date,
            lastCycleCount: new Date().toISOString().slice(0, 10),
            status: qty <= src.reorder_point ? 'LOW_STOCK' : 'IN_STOCK',
          });
        }

        await tx.insert(stockMovements).values([
          {
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku,
            warehouseId: fromWh.id,
            movementType: 'TRANSFER_OUT',
            qtyDelta: -qty,
            referenceType: 'STO',
            referenceId: stoRef,
            reason: `Inter-DC transfer to ${toWh.name}`,
            actorEmail: auth.email,
          },
          {
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku,
            warehouseId: toWh.id,
            movementType: 'TRANSFER_IN',
            qtyDelta: qty,
            referenceType: 'STO',
            referenceId: stoRef,
            reason: `Inter-DC transfer from ${fromWh.name}`,
            actorEmail: auth.email,
          },
        ]);

        return { stoRef, sku, qty, fromWarehouse: fromWh.name, toWarehouse: toWh.name, srcAvailable: srcNextAvail, destAvailable: destAvail };
      });

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.IMS_INVENTORY,
        partitionKey: sku,
        eventType: 'ims.inventory.transferred',
        sourceModule: 'IMS',
        actor: auth.email,
        summary: `STO ${stoRef}: Transferred ${qty} x ${sku} from ${fromWh.name} to ${toWh.name}`,
        payload: { stoRef, sku, qty, fromWarehouseId: fromWh.id, toWarehouseId: toWh.id },
      });

      res.status(201).json(ok(result, `Transferred ${qty} units of ${sku} (${stoRef})`));
    } catch (err) {
      next(err);
    }
  },
);

// PATCH /api/v1/inventory/:id/channel-buffers
inventoryRouter.patch('/:id/channel-buffers', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [bal] = await db
      .select()
      .from(inventoryBalances)
      .where(and(eq(inventoryBalances.id, req.params.id), eq(inventoryBalances.tenantId, auth.tenantId)))
      .limit(1);
    if (!bal) throw new AppError('RESOURCE_NOT_FOUND', 'Inventory record not found', [], undefined, 404);
    await assertWarehouseScope(auth, bal.warehouseId);

    const shopify = Math.max(0, Number(req.body?.shopify ?? bal.channelBuffers.shopify ?? 0));
    const amazon = Math.max(0, Number(req.body?.amazon ?? bal.channelBuffers.amazon ?? 0));
    const edi = Math.max(0, Number(req.body?.edi ?? bal.channelBuffers.edi ?? 0));
    const channelBuffers = { shopify, amazon, edi };

    const [updated] = await db
      .update(inventoryBalances)
      .set({ channelBuffers, updatedAt: new Date() })
      .where(eq(inventoryBalances.id, bal.id))
      .returning();

    const channelAtp = {
      shopify: Math.max(0, updated.available - shopify),
      amazon: Math.max(0, updated.available - amazon),
      edi: Math.max(0, updated.available - edi),
    };

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.IMS_INVENTORY,
      partitionKey: updated.sku,
      eventType: 'ims.channel_buffers.updated',
      sourceModule: 'IMS',
      actor: auth.email,
      summary: `Channel ATP buffers synced for ${updated.sku}`,
      payload: { sku: updated.sku, warehouseId: updated.warehouseId, channelBuffers, channelAtp },
    });

    res.json(ok({ ...updated, channelAtp }, 'Channel safety buffers updated'));
  } catch (err) {
    next(err);
  }
});

// ---------- LOTS & SERIALS (FEFO) ----------

inventoryRouter.get('/lots', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const skuFilter = String(req.query['sku'] || '').trim().toLowerCase();
    const statusFilter = String(req.query['status'] || '').toUpperCase();

    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouseMap(auth.tenantId),
      db
        .select()
        .from(lotBatches)
        .where(eq(lotBatches.tenantId, auth.tenantId))
        .orderBy(asc(lotBatches.expiryDate)),
    ]);

    let mapped = rows.map((l) => ({
      ...l,
      warehouse: whHelper.byId.get(l.warehouseId) ?? l.warehouseId,
    }));

    if (scopedWhIds) mapped = mapped.filter((l) => scopedWhIds.includes(l.warehouseId));
    if (warehouseFilter) mapped = mapped.filter((l) => l.warehouseId.toLowerCase() === warehouseFilter || l.warehouse.toLowerCase().includes(warehouseFilter));
    if (skuFilter) mapped = mapped.filter((l) => l.sku.toLowerCase().includes(skuFilter));
    if (statusFilter && statusFilter !== 'ALL') mapped = mapped.filter((l) => l.status === statusFilter);

    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/lots/:id/quarantine
inventoryRouter.post('/lots/:id/quarantine', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [lot] = await db
      .select()
      .from(lotBatches)
      .where(and(eq(lotBatches.id, req.params.id), eq(lotBatches.tenantId, auth.tenantId)))
      .limit(1);
    if (!lot) throw new AppError('RESOURCE_NOT_FOUND', 'Lot batch not found', [], undefined, 404);
    await assertWarehouseScope(auth, lot.warehouseId);

    if (lot.status === 'QUARANTINED') {
      res.json(ok(lot, 'Lot is already quarantined'));
      return;
    }

    const updated = await db.transaction(async (tx) => {
      const [row] = await tx
        .update(lotBatches)
        .set({ status: 'QUARANTINED' })
        .where(eq(lotBatches.id, lot.id))
        .returning();

      const [bal] = await tx
        .select()
        .from(inventoryBalances)
        .where(
          and(
            eq(inventoryBalances.tenantId, auth.tenantId),
            eq(inventoryBalances.warehouseId, lot.warehouseId),
            eq(inventoryBalances.sku, lot.sku),
          ),
        )
        .limit(1);

      if (bal && lot.qtyOnHand > 0) {
        const nextOnHand = Math.max(bal.reserved, bal.onHand - lot.qtyOnHand);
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

      return row;
    });

    res.json(ok(updated, `Lot ${lot.lotNumber} quarantined and removed from sellable ATP`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/lots/:id/release
inventoryRouter.post('/lots/:id/release', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [lot] = await db
      .select()
      .from(lotBatches)
      .where(and(eq(lotBatches.id, req.params.id), eq(lotBatches.tenantId, auth.tenantId)))
      .limit(1);
    if (!lot) throw new AppError('RESOURCE_NOT_FOUND', 'Lot batch not found', [], undefined, 404);
    await assertWarehouseScope(auth, lot.warehouseId);

    const today = new Date().toISOString().slice(0, 10);
    if (lot.expiryDate && lot.expiryDate < today) {
      throw new AppError(
        'EXPIRED_LOT_PICK_BLOCKED',
        `Lot ${lot.lotNumber} expired on ${lot.expiryDate} and cannot be released to sellable stock`,
        [`lotNumber: ${lot.lotNumber}`, `expiryDate: ${lot.expiryDate}`],
        undefined,
        422,
      );
    }

    const updated = await db.transaction(async (tx) => {
      const [row] = await tx
        .update(lotBatches)
        .set({ status: 'ACTIVE' })
        .where(eq(lotBatches.id, lot.id))
        .returning();

      if (lot.status === 'QUARANTINED' && lot.qtyOnHand > 0) {
        const [bal] = await tx
          .select()
          .from(inventoryBalances)
          .where(
            and(
              eq(inventoryBalances.tenantId, auth.tenantId),
              eq(inventoryBalances.warehouseId, lot.warehouseId),
              eq(inventoryBalances.sku, lot.sku),
            ),
          )
          .limit(1);
        if (bal) {
          const nextOnHand = bal.onHand + lot.qtyOnHand;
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
      }
      return row;
    });

    res.json(ok(updated, `Lot ${lot.lotNumber} released to ACTIVE`));
  } catch (err) {
    next(err);
  }
});

// ---------- BUNDLES / KITTING (Virtual ATP) ----------

inventoryRouter.get('/bundles', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [bundles, balances, whHelper] = await Promise.all([
      db.select().from(productBundles).where(eq(productBundles.tenantId, auth.tenantId)),
      db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId)),
      resolveWarehouseMap(auth.tenantId),
    ]);

    const enriched = bundles.map((b) => {
      let virtualAtp = Number.MAX_SAFE_INTEGER;
      for (const comp of b.components) {
        const bal = balances.find((i) => i.warehouseId === b.warehouseId && i.sku === comp.sku);
        const avail = bal ? bal.available : 0;
        const perKit = Math.max(1, Number((comp as { qty?: number; qtyPerKit?: number }).qty ?? (comp as { qtyPerKit?: number }).qtyPerKit ?? 1));
        virtualAtp = Math.min(virtualAtp, Math.floor(avail / perKit));
      }
      if (b.components.length === 0 || virtualAtp === Number.MAX_SAFE_INTEGER) virtualAtp = 0;
      return {
        ...b,
        components: b.components.map((c) => ({ ...c, qtyPerKit: c.qty })),
        warehouse: whHelper.byId.get(b.warehouseId) ?? b.warehouseId,
        virtualAtp,
      };
    });

    res.json(ok(enriched));
  } catch (err) {
    next(err);
  }
});

inventoryRouter.post('/bundles', requirePermission(Permissions.IMS_INVENTORY_ADJUST), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const kitSku = String(body.kitSku || '').trim();
    const name = String(body.name || '').trim();
    if (!kitSku || !name) {
      throw new AppError('VALIDATION_ERROR', 'kitSku and name are required', [], undefined, 400);
    }
    const whHelper = await resolveWarehouseMap(auth.tenantId);
    const wh = whHelper.resolve(String(body.warehouse || body.warehouseId || 'wh-newark-02'));
    await assertWarehouseScope(auth, wh.id);

    const [created] = await db
      .insert(productBundles)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        kitSku,
        name,
        channelPrice: Number(body.channelPrice || 0),
        warehouseId: wh.id,
        components: Array.isArray(body.components) ? body.components : [],
        status: body.status === 'DRAFT' ? 'DRAFT' : 'ACTIVE',
      })
      .returning();

    res.status(201).json(ok({ ...created, warehouse: wh.name }, `Bundle ${kitSku} created`));
  } catch (err) {
    next(err);
  }
});

// ---------- BLIND CYCLE COUNTS ----------

// GET /api/v1/inventory/cycle-counts (CRITICAL BLIND COUNT GUARD!)
inventoryRouter.get('/cycle-counts', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const statusFilter = String(req.query['status'] || '').toUpperCase();
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const canSeeSystemQty = auth.superAdmin || auth.permissions.includes(Permissions.IMS_INVENTORY_ADJUST);

    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouseMap(auth.tenantId),
      db
        .select()
        .from(cycleCountTasks)
        .where(eq(cycleCountTasks.tenantId, auth.tenantId))
        .orderBy(desc(cycleCountTasks.createdAt)),
    ]);

    let filtered = rows;
    if (scopedWhIds) filtered = filtered.filter((c) => scopedWhIds.includes(c.warehouseId));
    if (statusFilter && statusFilter !== 'ALL') filtered = filtered.filter((c) => c.status === statusFilter);
    if (warehouseFilter) {
      filtered = filtered.filter(
        (c) =>
          c.warehouseId.toLowerCase() === warehouseFilter ||
          (whHelper.byId.get(c.warehouseId) ?? '').toLowerCase().includes(warehouseFilter),
      );
    }

    // CRITICAL BLIND COUNT MASK: mask systemQty to null when PENDING and caller lacks IMS.INVENTORY.ADJUST
    const masked = filtered.map((c) => ({
      ...c,
      warehouse: whHelper.byId.get(c.warehouseId) ?? c.warehouseId,
      systemQty: c.status === 'PENDING' && !canSeeSystemQty ? null : c.systemQty,
    }));

    res.json(ok(masked));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/cycle-counts
inventoryRouter.post('/cycle-counts', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const sku = String(body.sku || '').trim();
    const whHelper = await resolveWarehouseMap(auth.tenantId);
    const wh = whHelper.resolve(String(body.warehouse || body.warehouseId || ''));
    if (!sku || !wh.id) {
      throw new AppError('VALIDATION_ERROR', 'warehouse and sku are required', [], undefined, 400);
    }
    await assertWarehouseScope(auth, wh.id);

    const [bal] = await db
      .select()
      .from(inventoryBalances)
      .where(
        and(
          eq(inventoryBalances.tenantId, auth.tenantId),
          eq(inventoryBalances.warehouseId, wh.id),
          eq(inventoryBalances.sku, sku),
        ),
      )
      .limit(1);

    const taskNumber = `CC-${Date.now().toString().slice(-6)}`;
    const [created] = await db
      .insert(cycleCountTasks)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        taskNumber,
        warehouseId: wh.id,
        binLocation: String(body.binLocation || bal?.binLocation || 'A-01-01'),
        sku,
        systemQty: bal ? bal.onHand : 0,
        countedQty: null,
        assignedTo: String(body.assignedTo || auth.email),
        status: 'PENDING',
      })
      .returning();

    const canSee = auth.superAdmin || auth.permissions.includes(Permissions.IMS_INVENTORY_ADJUST);
    res.status(201).json(
      ok(
        {
          ...created,
          productName: String(body.productName || bal?.name || sku),
          warehouse: wh.name,
          systemQty: canSee ? created.systemQty : null,
        },
        `Blind cycle count ${taskNumber} created`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/cycle-counts/:id/submit
inventoryRouter.post(
  '/cycle-counts/:id/submit',
  requirePermission(Permissions.WMS_RF_EXECUTE, Permissions.IMS_INVENTORY_ADJUST),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const countedQty = Number.parseInt(String(req.body?.countedQty), 10);
      if (!Number.isFinite(countedQty) || countedQty < 0) {
        throw new AppError('VALIDATION_ERROR', 'countedQty must be a non-negative integer', [], { countedQty: 'Invalid' }, 400);
      }

      const [task] = await db
        .select()
        .from(cycleCountTasks)
        .where(and(eq(cycleCountTasks.id, req.params.id), eq(cycleCountTasks.tenantId, auth.tenantId)))
        .limit(1);
      if (!task) throw new AppError('RESOURCE_NOT_FOUND', 'Cycle count task not found', [], undefined, 404);
      await assertWarehouseScope(auth, task.warehouseId);

      const nextStatus = countedQty === task.systemQty ? 'APPROVED' : 'VARIANCE';
      const [updated] = await db
        .update(cycleCountTasks)
        .set({ countedQty, status: nextStatus })
        .where(eq(cycleCountTasks.id, task.id))
        .returning();

      res.json(
        ok(
          updated,
          nextStatus === 'APPROVED'
            ? 'Cycle count matched system balance and auto-approved'
            : `Variance detected (counted ${countedQty} vs system ${task.systemQty}); pending supervisor approval`,
        ),
      );
    } catch (err) {
      next(err);
    }
  },
);

// POST /api/v1/inventory/cycle-counts/:id/approve
inventoryRouter.post(
  '/cycle-counts/:id/approve',
  requirePermission(Permissions.IMS_INVENTORY_ADJUST),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const [task] = await db
        .select()
        .from(cycleCountTasks)
        .where(and(eq(cycleCountTasks.id, req.params.id), eq(cycleCountTasks.tenantId, auth.tenantId)))
        .limit(1);
      if (!task) throw new AppError('RESOURCE_NOT_FOUND', 'Cycle count task not found', [], undefined, 404);
      await assertWarehouseScope(auth, task.warehouseId);

      if (task.countedQty === null || task.countedQty === undefined) {
        throw new AppError('INVALID_STATE_TRANSITION', 'Cannot approve cycle count before count is submitted', [], undefined, 409);
      }

      const delta = task.countedQty - task.systemQty;
      const updated = await db.transaction(async (tx) => {
        if (delta !== 0) {
          const [bal] = await tx
            .select()
            .from(inventoryBalances)
            .where(
              and(
                eq(inventoryBalances.tenantId, auth.tenantId),
                eq(inventoryBalances.warehouseId, task.warehouseId),
                eq(inventoryBalances.sku, task.sku),
              ),
            )
            .limit(1);

          if (bal) {
            const nextOnHand = bal.onHand + delta;
            if (nextOnHand < bal.reserved) {
              throw new AppError(
                'NEGATIVE_AVAILABLE_STOCK',
                `Variance delta (${delta}) drops onHand (${nextOnHand}) below reserved (${bal.reserved})`,
                [],
                undefined,
                422,
              );
            }
            const nextAvail = nextOnHand - bal.reserved;
            await tx
              .update(inventoryBalances)
              .set({
                onHand: nextOnHand,
                available: nextAvail,
                lastCycleCount: new Date().toISOString().slice(0, 10),
                status: nextAvail === 0 ? 'OUT_OF_STOCK' : nextAvail <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
                version: bal.version + 1,
                updatedAt: new Date(),
              })
              .where(eq(inventoryBalances.id, bal.id));
          }

          await tx.insert(stockMovements).values({
            id: crypto.randomUUID(),
            tenantId: auth.tenantId,
            sku: task.sku,
            warehouseId: task.warehouseId,
            movementType: 'CYCLE_ADJUST',
            qtyDelta: delta,
            referenceType: 'CYCLE_COUNT',
            referenceId: task.taskNumber,
            reason: `Approved cycle count variance (${task.taskNumber})`,
            actorEmail: auth.email,
          });
        }

        const [row] = await tx
          .update(cycleCountTasks)
          .set({ status: 'APPROVED' })
          .where(eq(cycleCountTasks.id, task.id))
          .returning();
        return row;
      });

      res.json(ok(updated, `Cycle count ${task.taskNumber} approved (delta ${delta})`));
    } catch (err) {
      next(err);
    }
  },
);

// POST /api/v1/inventory/cycle-counts/:id/recount
inventoryRouter.post(
  '/cycle-counts/:id/recount',
  requirePermission(Permissions.IMS_INVENTORY_ADJUST),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const [task] = await db
        .select()
        .from(cycleCountTasks)
        .where(and(eq(cycleCountTasks.id, req.params.id), eq(cycleCountTasks.tenantId, auth.tenantId)))
        .limit(1);
      if (!task) throw new AppError('RESOURCE_NOT_FOUND', 'Cycle count task not found', [], undefined, 404);
      await assertWarehouseScope(auth, task.warehouseId);

      const [updated] = await db
        .update(cycleCountTasks)
        .set({ countedQty: null, status: 'PENDING' })
        .where(eq(cycleCountTasks.id, task.id))
        .returning();

      res.json(ok(updated, `Cycle count ${task.taskNumber} reset for blind recount`));
    } catch (err) {
      next(err);
    }
  },
);

// ---------- STOCK MOVEMENTS LEDGER ----------

inventoryRouter.get('/movements', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const sku = String(req.query['sku'] || '').trim().toLowerCase();
    const warehouse = String(req.query['warehouse'] || '').trim().toLowerCase();
    const type = String(req.query['type'] || '').toUpperCase();
    const page = Math.max(0, Number.parseInt(String(req.query['page'] || '0'), 10) || 0);
    const size = Math.min(200, Math.max(1, Number.parseInt(String(req.query['size'] || '25'), 10) || 25));

    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouseMap(auth.tenantId),
      db
        .select()
        .from(stockMovements)
        .where(eq(stockMovements.tenantId, auth.tenantId))
        .orderBy(desc(stockMovements.createdAt)),
    ]);

    let mapped = rows.map((m) => ({
      ...m,
      timestamp: m.createdAt.toISOString(),
      warehouse: whHelper.byId.get(m.warehouseId) ?? m.warehouseId,
      delta: m.qtyDelta,
      type: m.movementType,
      reference: m.referenceId,
      actor: m.actorEmail,
    }));

    if (scopedWhIds) mapped = mapped.filter((m) => scopedWhIds.includes(m.warehouseId));
    if (sku) mapped = mapped.filter((m) => m.sku.toLowerCase().includes(sku));
    if (warehouse) mapped = mapped.filter((m) => m.warehouseId.toLowerCase() === warehouse || m.warehouse.toLowerCase().includes(warehouse));
    if (type && type !== 'ALL') mapped = mapped.filter((m) => m.type === type);

    res.json(ok(paginate(mapped.slice(page * size, (page + 1) * size), page, size, mapped.length)));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/inventory/:id/draft-reorder-po
inventoryRouter.post('/:id/draft-reorder-po', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [bal] = await db
      .select()
      .from(inventoryBalances)
      .where(and(eq(inventoryBalances.id, req.params.id), eq(inventoryBalances.tenantId, auth.tenantId)))
      .limit(1);
    if (!bal) throw new AppError('RESOURCE_NOT_FOUND', 'Inventory item not found', [], undefined, 404);
    await assertWarehouseScope(auth, bal.warehouseId);

    const qty = Math.max(Number(req.body?.qty || bal.reorderPoint * 2), 25);
    const poId = crypto.randomUUID();
    const poNumber = `PO-REO-${Date.now().toString().slice(-6)}`;
    const totalAmount = Number((qty * bal.unitCost).toFixed(2));

    const [po] = await db
      .insert(purchaseOrders)
      .values({
        id: poId,
        tenantId: auth.tenantId,
        poNumber,
        supplier: String(req.body?.supplier || 'Preferred Replenishment Supplier'),
        warehouseId: bal.warehouseId,
        sku: bal.sku,
        qty,
        itemsCount: 1,
        totalAmount,
        expectedDate: new Date(Date.now() + 7 * 86400_000).toISOString().slice(0, 10),
        matchStatus: 'PENDING',
        status: 'DRAFT',
      })
      .returning();

    await db.insert(notifications).values({
      id: crypto.randomUUID(),
      tenantId: auth.tenantId,
      title: `Reorder Draft PO ${poNumber}`,
      message: `Draft replenishment PO for ${qty} units of ${bal.sku} ($${totalAmount}).`,
      type: 'PO_APPROVAL',
      entityType: 'PURCHASE_ORDER',
      entityId: poId,
      status: 'PENDING',
    });

    res.status(201).json(ok(po, `Draft reorder PO ${poNumber} created`));
  } catch (err) {
    next(err);
  }
});
