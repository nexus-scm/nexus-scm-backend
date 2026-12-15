import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq, inArray } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  binLocations,
  carrierRateCards,
  inboundGrns,
  inventoryBalances,
  lotBatches,
  orderTimeline,
  pickingWaves,
  purchaseOrders,
  rfSessions,
  salesOrderLines,
  salesOrders,
  shipments,
  stockMovements,
  warehouses,
  yardAppointments,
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
import { AppError, KafkaTopics, Modules, Permissions, ok } from '../types/api.js';

export const warehousesRouter = Router();
export const wmsRouter = Router();

warehousesRouter.use(requireAuth, requireModule(Modules.WMS));
wmsRouter.use(requireAuth, requireModule(Modules.WMS));

function recommendBoxType(weightKg: number): string {
  if (weightKg <= 2.5) return 'Small Box (SM)';
  if (weightKg <= 10) return 'Medium Carton (MD)';
  if (weightKg <= 40) return 'Large Carton (LG)';
  return 'Freight Pallet';
}

async function resolveWarehouse(tenantId: string, input: string) {
  const whs = await db.select().from(warehouses).where(eq(warehouses.tenantId, tenantId));
  const clean = input.trim().toLowerCase();
  const hit = whs.find(
    (w) => w.id.toLowerCase() === clean || w.name.toLowerCase() === clean || w.code.toLowerCase() === clean,
  );
  return {
    whs,
    byId: new Map(whs.map((w) => [w.id, w.name])),
    match: hit ?? (whs[0] ? { id: input.trim() || whs[0].id, name: input.trim() || whs[0].name } : { id: input.trim(), name: input.trim() }),
  };
}

// ---------- WAREHOUSE NODES (/warehouses) ----------

warehousesRouter.get('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const scopedWhIds = await resolveScopedWarehouseIds(auth);
    let rows = await db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId));
    if (scopedWhIds) {
      rows = rows.filter((w) => scopedWhIds.includes(w.id));
    }
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

warehousesRouter.post('/', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const code = String(body.code || '').trim().toUpperCase();
    const name = String(body.name || '').trim();
    const region = String(body.region || 'US-East').trim();
    if (!code || !name) {
      throw new AppError('VALIDATION_ERROR', 'code and name are required', [], undefined, 400);
    }

    const [created] = await db
      .insert(warehouses)
      .values({
        id: `wh-${code.toLowerCase()}-${Date.now().toString(36)}`,
        tenantId: auth.tenantId,
        code,
        name,
        region,
        utilizationPct: Number(body.utilizationPct || 35),
        activeWaves: 0,
        openGrns: 0,
        pickRatePerHr: Number(body.pickRatePerHr || 140),
        dockDoorsTotal: Number(body.dockDoorsTotal || 16),
        dockDoorsActive: Number(body.dockDoorsActive || 6),
        status: 'HEALTHY',
      })
      .returning();

    res.status(201).json(ok(created, `Warehouse ${name} created`));
  } catch (err) {
    next(err);
  }
});

warehousesRouter.patch('/:id', async (req, res, next) => {
  try {
    const auth = req.auth!;
    await assertWarehouseScope(auth, req.params.id);
    const body = req.body ?? {};
    const updates: Partial<typeof warehouses.$inferInsert> = {};
    if (typeof body.name === 'string') updates.name = body.name.trim();
    if (typeof body.region === 'string') updates.region = body.region.trim();
    if (typeof body.utilizationPct === 'number') updates.utilizationPct = body.utilizationPct;
    if (typeof body.pickRatePerHr === 'number') updates.pickRatePerHr = body.pickRatePerHr;
    if (typeof body.dockDoorsTotal === 'number') updates.dockDoorsTotal = body.dockDoorsTotal;
    if (typeof body.dockDoorsActive === 'number') updates.dockDoorsActive = body.dockDoorsActive;
    if (['HEALTHY', 'PENDING', 'DELAYED'].includes(body.status)) updates.status = body.status;

    const [updated] = await db
      .update(warehouses)
      .set(updates)
      .where(and(eq(warehouses.id, req.params.id), eq(warehouses.tenantId, auth.tenantId)))
      .returning();

    if (!updated) throw new AppError('RESOURCE_NOT_FOUND', 'Warehouse not found', [], undefined, 404);
    res.json(ok(updated, 'Warehouse updated'));
  } catch (err) {
    next(err);
  }
});

// ---------- YARD APPOINTMENTS (/wms/yard-appointments) ----------

const YARD_TRANSITIONS: Record<string, string> = {
  SCHEDULED: 'CHECKED_IN',
  CHECKED_IN: 'AT_DOCK',
  AT_DOCK: 'DEPARTED',
};

wmsRouter.get('/yard-appointments', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouse(auth.tenantId, ''),
      db.select().from(yardAppointments).where(eq(yardAppointments.tenantId, auth.tenantId)).orderBy(desc(yardAppointments.createdAt)),
    ]);
    let mapped = rows.map((r) => ({ ...r, warehouse: whHelper.byId.get(r.warehouseId) ?? r.warehouseId }));
    if (scopedWhIds) mapped = mapped.filter((r) => scopedWhIds.includes(r.warehouseId));
    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

wmsRouter.post('/yard-appointments', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const whHelper = await resolveWarehouse(auth.tenantId, String(body.warehouse || body.warehouseId || ''));
    await assertWarehouseScope(auth, whHelper.match.id);

    const [created] = await db
      .insert(yardAppointments)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        appointmentNumber: `YARD-${Date.now().toString().slice(-6)}`,
        carrier: String(body.carrier || 'XPO Logistics'),
        trailerId: String(body.trailerId || `TRL-${Math.floor(Math.random() * 9000 + 1000)}`),
        warehouseId: whHelper.match.id,
        dock: String(body.dock || 'Dock-04'),
        type: body.type === 'OUTBOUND' ? 'OUTBOUND' : 'INBOUND',
        scheduledTime: String(body.scheduledTime || new Date(Date.now() + 3600_000).toISOString()),
        poOrManifest: String(body.poOrManifest || 'PO-PENDING'),
        status: 'SCHEDULED',
      })
      .returning();

    res.status(201).json(ok({ ...created, warehouse: whHelper.match.name }, 'Yard appointment scheduled'));
  } catch (err) {
    next(err);
  }
});

wmsRouter.patch('/yard-appointments/:id/advance', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [appt] = await db
      .select()
      .from(yardAppointments)
      .where(and(eq(yardAppointments.id, req.params.id), eq(yardAppointments.tenantId, auth.tenantId)))
      .limit(1);
    if (!appt) throw new AppError('RESOURCE_NOT_FOUND', 'Yard appointment not found', [], undefined, 404);
    await assertWarehouseScope(auth, appt.warehouseId);

    const nextStatus = YARD_TRANSITIONS[appt.status];
    if (!nextStatus) {
      throw new AppError('INVALID_STATE_TRANSITION', `Appointment already ${appt.status}`, [], undefined, 409);
    }

    const [updated] = await db
      .update(yardAppointments)
      .set({ status: nextStatus })
      .where(eq(yardAppointments.id, appt.id))
      .returning();

    res.json(ok(updated, `Yard appointment advanced to ${nextStatus}`));
  } catch (err) {
    next(err);
  }
});

// ---------- INBOUND GRNS & PUTAWAY (/wms/grns) ----------

wmsRouter.get('/grns', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouse(auth.tenantId, ''),
      db.select().from(inboundGrns).where(eq(inboundGrns.tenantId, auth.tenantId)).orderBy(desc(inboundGrns.createdAt)),
    ]);
    let mapped = rows.map((r) => ({ ...r, warehouse: whHelper.byId.get(r.warehouseId) ?? r.warehouseId }));
    if (scopedWhIds) mapped = mapped.filter((r) => scopedWhIds.includes(r.warehouseId));
    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

wmsRouter.post('/grns', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const poId = String(req.body?.poId || '').trim();
    const dock = String(req.body?.dock || 'Dock-02').trim();

    if (!poId) {
      throw new AppError('VALIDATION_ERROR', 'poId is required', [], { poId: 'Required' }, 400);
    }

    const [po] = await db
      .select()
      .from(purchaseOrders)
      .where(and(eq(purchaseOrders.id, poId), eq(purchaseOrders.tenantId, auth.tenantId)))
      .limit(1);
    if (!po) throw new AppError('RESOURCE_NOT_FOUND', 'Purchase Order not found', [], undefined, 404);
    await assertWarehouseScope(auth, po.warehouseId);

    if (po.status !== 'APPROVED' && po.status !== 'IN_TRANSIT') {
      throw new AppError(
        'INVALID_STATE_TRANSITION',
        `Cannot create GRN from PO ${po.poNumber} in ${po.status} status; PO must be APPROVED`,
        [],
        undefined,
        409,
      );
    }

    const [created] = await db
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

    res.status(201).json(ok(created, `GRN ${created.grnNumber} created for ${po.poNumber}`));
  } catch (err) {
    next(err);
  }
});

wmsRouter.post('/grns/:id/putaway', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [grn] = await db
      .select()
      .from(inboundGrns)
      .where(and(eq(inboundGrns.id, req.params.id), eq(inboundGrns.tenantId, auth.tenantId)))
      .limit(1);
    if (!grn) throw new AppError('RESOURCE_NOT_FOUND', 'GRN not found', [], undefined, 404);
    await assertWarehouseScope(auth, grn.warehouseId);

    if (grn.status === 'COMPLETED') {
      throw new AppError('INVALID_STATE_TRANSITION', 'GRN is already completed', [], undefined, 409);
    }

    const receivedQty = Number.parseInt(String(req.body?.receivedQty ?? grn.expectedQty), 10);
    const putawayBin = String(req.body?.putawayBin || grn.putawayBin || 'A-01-01').trim();
    const batch = typeof req.body?.batch === 'string' && req.body.batch.trim() ? req.body.batch.trim() : null;
    const expiryDate = typeof req.body?.expiryDate === 'string' && req.body.expiryDate.trim() ? req.body.expiryDate.trim() : null;
    const serials: string[] = Array.isArray(req.body?.serials) ? req.body.serials : [];

    if (!Number.isFinite(receivedQty) || receivedQty <= 0) {
      throw new AppError('VALIDATION_ERROR', 'receivedQty must be positive', [], undefined, 400);
    }

    const updated = await db.transaction(async (tx) => {
      const [row] = await tx
        .update(inboundGrns)
        .set({ receivedQty, putawayBin, status: 'COMPLETED' })
        .where(eq(inboundGrns.id, grn.id))
        .returning();

      const [bal] = await tx
        .select()
        .from(inventoryBalances)
        .where(
          and(
            eq(inventoryBalances.tenantId, auth.tenantId),
            eq(inventoryBalances.warehouseId, grn.warehouseId),
            eq(inventoryBalances.sku, grn.sku),
          ),
        )
        .limit(1);

      if (bal) {
        const nextOnHand = bal.onHand + receivedQty;
        const nextAvail = nextOnHand - bal.reserved;
        await tx
          .update(inventoryBalances)
          .set({
            onHand: nextOnHand,
            available: nextAvail,
            binLocation: putawayBin,
            status: nextAvail === 0 ? 'OUT_OF_STOCK' : nextAvail <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
            version: bal.version + 1,
            updatedAt: new Date(),
          })
          .where(eq(inventoryBalances.id, bal.id));
      } else {
        await tx.insert(inventoryBalances).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          sku: grn.sku,
          name: grn.sku,
          warehouseId: grn.warehouseId,
          batch: batch ?? `LOT-${Date.now().toString().slice(-4)}`,
          binLocation: putawayBin,
          abcClass: 'A',
          onHand: receivedQty,
          reserved: 0,
          available: receivedQty,
          reorderPoint: 20,
          unitCost: 45,
          expiryDate,
          lastCycleCount: new Date().toISOString().slice(0, 10),
          status: 'IN_STOCK',
        });
      }

      if (batch) {
        await tx.insert(lotBatches).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          lotNumber: batch,
          sku: grn.sku,
          productName: bal?.name ?? grn.sku,
          warehouseId: grn.warehouseId,
          binLocation: putawayBin,
          mfgDate: new Date().toISOString().slice(0, 10),
          expiryDate: expiryDate ?? new Date(Date.now() + 365 * 86400_000).toISOString().slice(0, 10),
          qtyOnHand: receivedQty,
          serialTracking: serials.length > 0,
          serials,
          status: 'ACTIVE',
        });
      }

      await tx.insert(stockMovements).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        sku: grn.sku,
        warehouseId: grn.warehouseId,
        movementType: 'GRN_PUTAWAY',
        qtyDelta: receivedQty,
        referenceType: 'GRN',
        referenceId: grn.grnNumber,
        reason: `Inbound GRN putaway to ${putawayBin}`,
        actorEmail: auth.email,
      });

      await tx
        .update(purchaseOrders)
        .set({
          status: 'COMPLETED',
          matchStatus: receivedQty === grn.expectedQty ? 'MATCHED' : 'DISPUTED',
        })
        .where(and(eq(purchaseOrders.tenantId, auth.tenantId), eq(purchaseOrders.poNumber, grn.poNumber)));

      return row;
    });

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.WMS_WAREHOUSE,
      partitionKey: grn.grnNumber,
      eventType: 'wms.grn.putaway',
      sourceModule: 'WMS',
      actor: auth.email,
      summary: `GRN ${grn.grnNumber} putaway completed (+${receivedQty} x ${grn.sku} to ${putawayBin})`,
      payload: { grnId: grn.id, sku: grn.sku, warehouseId: grn.warehouseId, receivedQty, putawayBin },
    });

    res.json(ok(updated, `GRN ${grn.grnNumber} putaway completed`));
  } catch (err) {
    next(err);
  }
});

// ---------- PICKING WAVES (/wms/waves) ----------

wmsRouter.get('/waves', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouse(auth.tenantId, ''),
      db.select().from(pickingWaves).where(eq(pickingWaves.tenantId, auth.tenantId)).orderBy(desc(pickingWaves.createdAt)),
    ]);
    let mapped = rows.map((r) => ({ ...r, warehouse: whHelper.byId.get(r.warehouseId) ?? r.warehouseId }));
    if (scopedWhIds) mapped = mapped.filter((r) => scopedWhIds.includes(r.warehouseId));
    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

wmsRouter.post('/waves', requirePermission(Permissions.WMS_WAVE_RELEASE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const whHelper = await resolveWarehouse(auth.tenantId, String(body.warehouse || body.warehouseId || ''));
    await assertWarehouseScope(auth, whHelper.match.id);

    const orderIds: string[] = Array.isArray(body.orderIds) ? body.orderIds : [];
    const boundOrders = orderIds.length
      ? await db
          .select()
          .from(salesOrders)
          .where(and(eq(salesOrders.tenantId, auth.tenantId), inArray(salesOrders.id, orderIds)))
      : await db
          .select()
          .from(salesOrders)
          .where(
            and(
              eq(salesOrders.tenantId, auth.tenantId),
              eq(salesOrders.warehouseId, whHelper.match.id),
              eq(salesOrders.status, 'ALLOCATED'),
            ),
          )
          .limit(10);

    const waveNumber = `WAV-${Date.now().toString().slice(-6)}`;
    const units = boundOrders.reduce((s, o) => s + o.itemsCount, 0);

    const created = await db.transaction(async (tx) => {
      const [wave] = await tx
        .insert(pickingWaves)
        .values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          waveNumber,
          warehouseId: whHelper.match.id,
          zone: String(body.zone || 'Zone-A'),
          orderIds: boundOrders.map((o) => o.id),
          units,
          pickerTeam: String(body.pickerTeam || 'Alpha Pick Team'),
          progressPct: 0,
          strategy: String(body.strategy || 'Batch Pick'),
          status: 'NEW',
        })
        .returning();

      for (const ord of boundOrders) {
        await tx
          .update(salesOrders)
          .set({ status: 'PICKING', waveNumber, updatedAt: new Date() })
          .where(eq(salesOrders.id, ord.id));

        await tx.insert(orderTimeline).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          orderId: ord.id,
          eventType: 'WAVE_ASSIGNED',
          message: `Assigned to picking wave ${waveNumber}`,
          actor: auth.email,
        });
      }

      return { ...wave, orders: wave.orderIds.length };
    });

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.WMS_WAREHOUSE,
      partitionKey: waveNumber,
      eventType: 'wms.wave.released',
      sourceModule: 'WMS',
      actor: auth.email,
      summary: `Wave ${waveNumber} released with ${boundOrders.length} orders (${units} units)`,
      payload: { waveId: created.id, waveNumber, warehouseId: whHelper.match.id, orderCount: boundOrders.length },
    });

    res.status(201).json(ok({ ...created, warehouse: whHelper.match.name }, `Wave ${waveNumber} released`));
  } catch (err) {
    next(err);
  }
});

wmsRouter.patch('/waves/:id/advance', requirePermission(Permissions.WMS_WAVE_RELEASE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [wave] = await db
      .select()
      .from(pickingWaves)
      .where(and(eq(pickingWaves.id, req.params.id), eq(pickingWaves.tenantId, auth.tenantId)))
      .limit(1);
    if (!wave) throw new AppError('RESOURCE_NOT_FOUND', 'Wave not found', [], undefined, 404);
    await assertWarehouseScope(auth, wave.warehouseId);

    const nextStatus = wave.status === 'NEW' ? 'PICKING' : wave.status === 'PICKING' ? 'COMPLETED' : null;
    if (!nextStatus) {
      throw new AppError('INVALID_STATE_TRANSITION', `Wave ${wave.waveNumber} is already COMPLETED`, [], undefined, 409);
    }

    const [updated] = await db
      .update(pickingWaves)
      .set({ status: nextStatus, progressPct: nextStatus === 'COMPLETED' ? 100 : 50 })
      .where(eq(pickingWaves.id, wave.id))
      .returning();

    res.json(ok(updated, `Wave ${wave.waveNumber} advanced to ${nextStatus}`));
  } catch (err) {
    next(err);
  }
});

wmsRouter.get('/waves/:id/pick-list', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [wave] = await db
      .select()
      .from(pickingWaves)
      .where(and(eq(pickingWaves.id, req.params.id), eq(pickingWaves.tenantId, auth.tenantId)))
      .limit(1);
    if (!wave) throw new AppError('RESOURCE_NOT_FOUND', 'Wave not found', [], undefined, 404);
    await assertWarehouseScope(auth, wave.warehouseId);

    const boundOrders = wave.orderIds.length
      ? await db.select().from(salesOrders).where(and(eq(salesOrders.tenantId, auth.tenantId), inArray(salesOrders.id, wave.orderIds)))
      : [];
    const lines = boundOrders.length
      ? await db
          .select()
          .from(salesOrderLines)
          .where(and(eq(salesOrderLines.tenantId, auth.tenantId), inArray(salesOrderLines.orderId, boundOrders.map((o) => o.id))))
      : [];

    res.json(
      ok({
        documentType: 'PICK_LIST',
        generatedAt: new Date().toISOString(),
        wave,
        orders: boundOrders.map((o) => ({
          orderNumber: o.orderNumber,
          customer: o.customer,
          priority: o.priority,
          lines: lines.filter((l) => l.orderId === o.id),
        })),
      }),
    );
  } catch (err) {
    next(err);
  }
});

// ---------- BIN LOCATIONS (/wms/bins) ----------

wmsRouter.get('/bins', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const warehouseFilter = String(req.query['warehouse'] || '').trim().toLowerCase();
    const zoneFilter = String(req.query['zone'] || '').trim().toLowerCase();
    const typeFilter = String(req.query['type'] || '').trim().toLowerCase();

    const [scopedWhIds, whHelper, rows] = await Promise.all([
      resolveScopedWarehouseIds(auth),
      resolveWarehouse(auth.tenantId, ''),
      db.select().from(binLocations).where(eq(binLocations.tenantId, auth.tenantId)),
    ]);

    let mapped = rows.map((b) => ({ ...b, warehouse: whHelper.byId.get(b.warehouseId) ?? b.warehouseId }));
    if (scopedWhIds) mapped = mapped.filter((b) => scopedWhIds.includes(b.warehouseId));
    if (warehouseFilter) mapped = mapped.filter((b) => b.warehouseId.toLowerCase() === warehouseFilter || b.warehouse.toLowerCase().includes(warehouseFilter));
    if (zoneFilter) mapped = mapped.filter((b) => b.zone.toLowerCase().includes(zoneFilter));
    if (typeFilter) mapped = mapped.filter((b) => b.type.toLowerCase().includes(typeFilter));

    res.json(ok(mapped));
  } catch (err) {
    next(err);
  }
});

wmsRouter.post('/bins', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const whHelper = await resolveWarehouse(auth.tenantId, String(body.warehouse || body.warehouseId || ''));
    await assertWarehouseScope(auth, whHelper.match.id);

    const [created] = await db
      .insert(binLocations)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        warehouseId: whHelper.match.id,
        zone: String(body.zone || 'Zone-A'),
        aisle: String(body.aisle || 'A01'),
        bin: String(body.bin || `B-${Date.now().toString().slice(-3)}`),
        type: String(body.type || 'Pickable'),
        capacityPct: Number(body.capacityPct || 0),
        skuAssigned: typeof body.skuAssigned === 'string' ? body.skuAssigned : null,
      })
      .returning();

    res.status(201).json(ok({ ...created, warehouse: whHelper.match.name }, 'Bin location created'));
  } catch (err) {
    next(err);
  }
});

wmsRouter.patch('/bins/:id', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [existing] = await db
      .select()
      .from(binLocations)
      .where(and(eq(binLocations.id, req.params.id), eq(binLocations.tenantId, auth.tenantId)))
      .limit(1);
    if (!existing) throw new AppError('RESOURCE_NOT_FOUND', 'Bin location not found', [], undefined, 404);
    await assertWarehouseScope(auth, existing.warehouseId);

    const updates: Partial<typeof binLocations.$inferInsert> = {};
    if (typeof req.body?.capacityPct === 'number') updates.capacityPct = req.body.capacityPct;
    if (typeof req.body?.skuAssigned === 'string' || req.body?.skuAssigned === null) updates.skuAssigned = req.body.skuAssigned;
    if (typeof req.body?.type === 'string') updates.type = req.body.type;

    const [updated] = await db.update(binLocations).set(updates).where(eq(binLocations.id, existing.id)).returning();
    res.json(ok(updated, 'Bin location updated'));
  } catch (err) {
    next(err);
  }
});

// ---------- RF SCANNER PACK-SHIP & PICK STATION (/wms/rf/*) [Permission: WMS.RF.EXECUTE] ----------

// GET /api/v1/wms/rf/queue?mode=PACK_SHIP|PICK_RF|RECEIVE_GRN&warehouse=
wmsRouter.get('/rf/queue', requirePermission(Permissions.WMS_RF_EXECUTE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const mode = String(req.query['mode'] || 'PACK_SHIP').toUpperCase();
    const scopedWhIds = await resolveScopedWarehouseIds(auth);

    if (mode === 'RECEIVE_GRN') {
      let grns = await db
        .select()
        .from(inboundGrns)
        .where(and(eq(inboundGrns.tenantId, auth.tenantId), inArray(inboundGrns.status, ['PENDING', 'PROCESSING'])));
      if (scopedWhIds) grns = grns.filter((g) => scopedWhIds.includes(g.warehouseId));
      res.json(ok({ mode, items: grns }));
      return;
    }

    const statuses = mode === 'PICK_RF' ? ['ALLOCATED', 'PICKING'] : ['ALLOCATED', 'PICKING'];
    let orders = await db
      .select()
      .from(salesOrders)
      .where(and(eq(salesOrders.tenantId, auth.tenantId), inArray(salesOrders.status, statuses)));
    if (scopedWhIds) orders = orders.filter((o) => scopedWhIds.includes(o.warehouseId));

    const activeSessions = await db
      .select()
      .from(rfSessions)
      .where(and(eq(rfSessions.tenantId, auth.tenantId), eq(rfSessions.status, 'ACTIVE')));

    const items = orders.map((o) => {
      const lock = activeSessions.find((s) => s.referenceId === o.id && s.lockedUntil.getTime() > Date.now());
      return {
        ...o,
        lockedBy: lock ? lock.operatorEmail : null,
        sessionId: lock ? lock.id : null,
      };
    });

    res.json(ok({ mode, items }));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/wms/rf/sessions { mode, referenceId } -> 15m operator lock (409 TASK_LOCKED_BY_OPERATOR)
wmsRouter.post('/rf/sessions', requirePermission(Permissions.WMS_RF_EXECUTE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const mode = ['PACK_SHIP', 'PICK_RF', 'RECEIVE_GRN'].includes(req.body?.mode) ? req.body.mode : 'PACK_SHIP';
    const referenceId = String(req.body?.referenceId || '').trim();
    if (!referenceId) {
      throw new AppError('VALIDATION_ERROR', 'referenceId is required', [], { referenceId: 'Required' }, 400);
    }

    let referenceNumber = referenceId;
    let warehouseId = '';
    let expectedLines: Array<{ sku: string; name: string; qty: number }> = [];

    if (mode === 'RECEIVE_GRN') {
      const [grn] = await db
        .select()
        .from(inboundGrns)
        .where(and(eq(inboundGrns.id, referenceId), eq(inboundGrns.tenantId, auth.tenantId)))
        .limit(1);
      if (!grn) throw new AppError('RESOURCE_NOT_FOUND', 'GRN not found', [], undefined, 404);
      referenceNumber = grn.grnNumber;
      warehouseId = grn.warehouseId;
      expectedLines = [{ sku: grn.sku, name: grn.sku, qty: grn.expectedQty }];
    } else {
      const [order] = await db
        .select()
        .from(salesOrders)
        .where(and(eq(salesOrders.id, referenceId), eq(salesOrders.tenantId, auth.tenantId)))
        .limit(1);
      if (!order) throw new AppError('RESOURCE_NOT_FOUND', 'Order not found', [], undefined, 404);
      referenceNumber = order.orderNumber;
      warehouseId = order.warehouseId;
      const lines = await db
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));
      expectedLines = lines.map((l) => ({ sku: l.sku, name: l.name, qty: l.qty }));
    }

    await assertWarehouseScope(auth, warehouseId);

    // Check active operator lock (15m TTL)
    const activeLocks = await db
      .select()
      .from(rfSessions)
      .where(
        and(
          eq(rfSessions.tenantId, auth.tenantId),
          eq(rfSessions.referenceId, referenceId),
          eq(rfSessions.status, 'ACTIVE'),
        ),
      );

    const liveLock = activeLocks.find((s) => s.lockedUntil.getTime() > Date.now());
    if (liveLock && liveLock.operatorId !== auth.userId) {
      throw new AppError(
        'TASK_LOCKED_BY_OPERATOR',
        `Task ${referenceNumber} is currently locked by ${liveLock.operatorEmail} until ${liveLock.lockedUntil.toISOString()}`,
        [`operator: ${liveLock.operatorEmail}`],
        undefined,
        409,
      );
    }

    if (liveLock && liveLock.operatorId === auth.userId) {
      res.json(ok({ session: liveLock, expectedLines }, 'Resumed existing RF session'));
      return;
    }

    const [created] = await db
      .insert(rfSessions)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        mode,
        referenceId,
        referenceNumber,
        warehouseId,
        operatorId: auth.userId,
        operatorEmail: auth.email,
        scannedLines: {},
        scannedSerials: [],
        status: 'ACTIVE',
        lockedUntil: new Date(Date.now() + 15 * 60_000),
      })
      .returning();

    res.status(201).json(ok({ session: created, expectedLines }, `RF session locked for ${referenceNumber}`));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/wms/rf/sessions/:sessionId/scan { barcode, qty?, serial? }
wmsRouter.post('/rf/sessions/:sessionId/scan', requirePermission(Permissions.WMS_RF_EXECUTE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const barcode = String(req.body?.barcode || '').trim();
    const scanQty = Math.max(1, Number.parseInt(String(req.body?.qty || '1'), 10) || 1);
    const serial = typeof req.body?.serial === 'string' && req.body.serial.trim() ? req.body.serial.trim() : null;

    if (!barcode) {
      throw new AppError('VALIDATION_ERROR', 'barcode is required', [], { barcode: 'Required' }, 400);
    }

    const [session] = await db
      .select()
      .from(rfSessions)
      .where(and(eq(rfSessions.id, req.params.sessionId), eq(rfSessions.tenantId, auth.tenantId)))
      .limit(1);
    if (!session) throw new AppError('RESOURCE_NOT_FOUND', 'RF session not found', [], undefined, 404);
    if (session.status !== 'ACTIVE') {
      throw new AppError('INVALID_STATE_TRANSITION', `RF session is ${session.status}`, [], undefined, 409);
    }
    if (session.operatorId !== auth.userId) {
      throw new AppError('TASK_LOCKED_BY_OPERATOR', `Session belongs to ${session.operatorEmail}`, [], undefined, 409);
    }

    const lines = await db
      .select()
      .from(salesOrderLines)
      .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, session.referenceId)));

    const matchedLine = lines.find((l) => l.sku.toLowerCase() === barcode.toLowerCase());
    if (!matchedLine) {
      throw new AppError(
        'RF_UNEXPECTED_SKU',
        `Scanned barcode '${barcode}' does not match any expected line on ${session.referenceNumber}`,
        [`barcode: ${barcode}`, `expectedSkus: ${lines.map((l) => l.sku).join(', ')}`],
        undefined,
        422,
      );
    }

    const currentScanned = Number(session.scannedLines[matchedLine.sku] || 0);
    if (currentScanned + scanQty > matchedLine.qty) {
      throw new AppError(
        'RF_OVERSCAN_EXCEEDED',
        `Scan exceeds required qty for ${matchedLine.sku} (${currentScanned + scanQty} > ${matchedLine.qty})`,
        [`sku: ${matchedLine.sku}`, `scanned: ${currentScanned}`, `required: ${matchedLine.qty}`],
        undefined,
        422,
      );
    }

    const nextSerials = [...session.scannedSerials];
    if (serial) {
      if (nextSerials.includes(serial)) {
        throw new AppError('RF_DUPLICATE_SERIAL', `Serial '${serial}' was already scanned in this session`, [], undefined, 409);
      }
      nextSerials.push(serial);
    }

    const nextScannedLines = {
      ...session.scannedLines,
      [matchedLine.sku]: currentScanned + scanQty,
    };

    const [updated] = await db
      .update(rfSessions)
      .set({
        scannedLines: nextScannedLines,
        scannedSerials: nextSerials,
        lockedUntil: new Date(Date.now() + 15 * 60_000),
        updatedAt: new Date(),
      })
      .where(eq(rfSessions.id, session.id))
      .returning();

    const totalScannedUnits = Object.values(nextScannedLines).reduce((s, n) => s + Number(n), 0);
    const totalRequiredUnits = lines.reduce((s, l) => s + l.qty, 0);
    const estimatedWeightKg = Number((totalScannedUnits * 0.85).toFixed(2));

    res.json(
      ok({
        session: updated,
        scannedSku: matchedLine.sku,
        progress: {
          scannedUnits: totalScannedUnits,
          requiredUnits: totalRequiredUnits,
          complete: totalScannedUnits >= totalRequiredUnits,
        },
        cartonization: {
          estimatedWeightKg,
          recommendedBoxType: recommendBoxType(estimatedWeightKg),
        },
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/wms/rf/quote-rates { weightKg, originWarehouse, destination }
wmsRouter.post('/rf/quote-rates', requirePermission(Permissions.WMS_RF_EXECUTE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const weightKg = Math.max(0.5, Number(req.body?.weightKg || 1));
    const cards = await db.select().from(carrierRateCards).where(eq(carrierRateCards.tenantId, auth.tenantId));

    const quotes = (
      cards.length > 0
        ? cards
        : [
            { carrier: 'FedEx', service: 'Priority Overnight', baseRate: 14.5, perKgRate: 2.8, etaDays: 1 },
            { carrier: 'UPS', service: '2nd Day Air', baseRate: 9.8, perKgRate: 1.9, etaDays: 2 },
            { carrier: 'DHL', service: 'Ground Express', baseRate: 6.5, perKgRate: 1.25, etaDays: 4 },
          ]
    )
      .map((c) => ({
        carrier: c.carrier,
        service: c.service,
        transitDays: c.etaDays,
        etaDays: c.etaDays,
        weightKg,
        estimatedCost: Number((c.baseRate + c.perKgRate * Math.max(0.5, weightKg)).toFixed(2)),
        recommendedBoxType: recommendBoxType(weightKg),
      }))
      .sort((a, b) => a.estimatedCost - b.estimatedCost);

    res.json(ok(quotes));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/wms/rf/sessions/:sessionId/seal-ship (Idempotency-Key, 422 RF_INCOMPLETE_SCAN, returns ShipmentRecord + 4x6 AWB_LABEL)
wmsRouter.post(
  '/rf/sessions/:sessionId/seal-ship',
  requirePermission(Permissions.WMS_RF_EXECUTE),
  idempotencyMiddleware,
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const [session] = await db
        .select()
        .from(rfSessions)
        .where(and(eq(rfSessions.id, req.params.sessionId), eq(rfSessions.tenantId, auth.tenantId)))
        .limit(1);
      if (!session) throw new AppError('RESOURCE_NOT_FOUND', 'RF session not found', [], undefined, 404);
      if (session.status !== 'ACTIVE') {
        throw new AppError('INVALID_STATE_TRANSITION', `RF session is already ${session.status}`, [], undefined, 409);
      }

      const [order] = await db
        .select()
        .from(salesOrders)
        .where(and(eq(salesOrders.id, session.referenceId), eq(salesOrders.tenantId, auth.tenantId)))
        .limit(1);
      if (!order) throw new AppError('RESOURCE_NOT_FOUND', 'Linked order not found', [], undefined, 404);

      const lines = await db
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, auth.tenantId), eq(salesOrderLines.orderId, order.id)));

      // Reject incomplete scans
      for (const line of lines) {
        const scanned = Number(session.scannedLines[line.sku] || 0);
        if (scanned < line.qty) {
          throw new AppError(
            'RF_INCOMPLETE_SCAN',
            `Incomplete scan for ${line.sku}: scanned ${scanned} of ${line.qty}`,
            [`sku: ${line.sku}`, `scanned: ${scanned}`, `required: ${line.qty}`],
            undefined,
            422,
          );
        }
      }

      const weightKg = Math.max(0.5, Number(req.body?.weightKg || 2.2));
      const boxType = String(req.body?.boxType || recommendBoxType(weightKg));
      const carrier = String(req.body?.carrier || 'FedEx');
      const service = String(req.body?.service || 'Priority Overnight');
      const awb = `AWB-${carrier.slice(0, 3).toUpperCase()}-${Date.now().toString().slice(-7)}`;
      const manifest = `MAN-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-${order.warehouseId.slice(-4).toUpperCase()}`;

      const result = await db.transaction(async (tx) => {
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
            const nextOnHand = Math.max(0, bal.onHand - line.qty);
            const nextReserved = Math.max(0, bal.reserved - Math.min(bal.reserved, line.allocated || line.qty));
            const nextAvail = Math.max(0, nextOnHand - nextReserved);
            await tx
              .update(inventoryBalances)
              .set({
                onHand: nextOnHand,
                reserved: nextReserved,
                available: nextAvail,
                status: nextAvail === 0 ? 'OUT_OF_STOCK' : nextAvail <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK',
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
              qtyDelta: -line.qty,
              referenceType: 'SHIPMENT',
              referenceId: awb,
              reason: `RF Station pack & ship (${boxType})`,
              actorEmail: auth.email,
            });
          }
        }

        await tx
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
          .where(eq(salesOrders.id, order.id));

        await tx
          .update(rfSessions)
          .set({ status: 'SEALED', updatedAt: new Date() })
          .where(eq(rfSessions.id, session.id));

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
            destination: `${order.customer} Delivery Hub`,
            eta: new Date(Date.now() + 2 * 86400_000).toISOString().slice(0, 10),
            cost: Number((10.5 + weightKg * 2.2).toFixed(2)),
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
          eventType: 'RF_PACK_SHIP',
          message: `RF Station sealed & shipped (${boxType}, ${weightKg}kg) via ${carrier} — AWB ${awb}`,
          actor: auth.email,
        });

        return shipment;
      });

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.TMS_LOGISTICS,
        partitionKey: awb,
        eventType: 'wms.rf.sealed_and_shipped',
        sourceModule: 'WMS',
        actor: auth.email,
        summary: `RF Pack-Ship completed for ${order.orderNumber} -> AWB ${awb}`,
        payload: { orderId: order.id, awb, carrier, boxType, weightKg },
      });

      res.status(201).json(
        ok(
          {
            shipment: result,
            label: {
              documentType: 'AWB_LABEL',
              format: '4x6_THERMAL',
              awb: result.awb,
              orderNumber: order.orderNumber,
              carrier,
              service,
              originWarehouse: order.warehouseId,
              recipient: order.customer,
              destination: result.destination,
              boxType,
              weightKg,
              barcode: result.awb,
              printedAt: new Date().toISOString(),
            },
          },
          `Order ${order.orderNumber} sealed and shipped with AWB ${awb}`,
        ),
      );
    } catch (err) {
      next(err);
    }
  },
);
