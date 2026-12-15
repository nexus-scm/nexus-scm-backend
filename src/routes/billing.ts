import { Router } from 'express';
import { and, desc, eq } from 'drizzle-orm';
import { db } from '../db/index.js';
import { settlements, threePlBills, warehouses } from '../db/schema.js';
import { requireAuth, requireModule, requirePermission } from '../middleware/auth.js';
import { eventBus } from '../services/eventBus.js';
import { AppError, KafkaTopics, Modules, Permissions, ok } from '../types/api.js';

export const billingRouter = Router();

billingRouter.use(requireAuth, requireModule(Modules.BILLING_3PL));

// GET /api/v1/billing/settlements
billingRouter.get('/settlements', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(settlements)
      .where(eq(settlements.tenantId, req.auth!.tenantId))
      .orderBy(desc(settlements.createdAt));
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/billing/settlements/:id/reconcile (permission: BILLING.SETTLEMENT.APPROVE)
billingRouter.post(
  '/settlements/:id/reconcile',
  requirePermission(Permissions.BILLING_SETTLEMENT_APPROVE),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const [row] = await db
        .select()
        .from(settlements)
        .where(and(eq(settlements.id, req.params.id), eq(settlements.tenantId, auth.tenantId)))
        .limit(1);
      if (!row) throw new AppError('RESOURCE_NOT_FOUND', 'Settlement record not found', [], undefined, 404);

      const [updated] = await db
        .update(settlements)
        .set({ status: 'RECONCILED', variance: 0 })
        .where(eq(settlements.id, row.id))
        .returning();

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.BILLING_FINANCE,
        partitionKey: row.ref,
        eventType: 'billing.settlement.reconciled',
        sourceModule: 'BILLING',
        actor: auth.email,
        summary: `Settlement ${row.ref} (${row.channel}) reconciled for $${row.netPayout}`,
        payload: { settlementId: row.id, ref: row.ref, netPayout: row.netPayout },
      });

      res.json(ok(updated, `Settlement ${row.ref} reconciled`));
    } catch (err) {
      next(err);
    }
  },
);

// POST /api/v1/billing/settlements/:id/dispute (permission: BILLING.SETTLEMENT.APPROVE)
billingRouter.post(
  '/settlements/:id/dispute',
  requirePermission(Permissions.BILLING_SETTLEMENT_APPROVE),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const disputeNote = String(req.body?.disputeNote || 'Fee variance flagged for marketplace audit').trim();
      const [row] = await db
        .select()
        .from(settlements)
        .where(and(eq(settlements.id, req.params.id), eq(settlements.tenantId, auth.tenantId)))
        .limit(1);
      if (!row) throw new AppError('RESOURCE_NOT_FOUND', 'Settlement record not found', [], undefined, 404);

      const [updated] = await db
        .update(settlements)
        .set({ status: 'DISPUTED', disputeNote })
        .where(eq(settlements.id, row.id))
        .returning();

      res.json(ok(updated, `Settlement ${row.ref} marked DISPUTED`));
    } catch (err) {
      next(err);
    }
  },
);

// GET /api/v1/billing/3pl
billingRouter.get('/3pl', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [whRows, rows] = await Promise.all([
      db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId)),
      db.select().from(threePlBills).where(eq(threePlBills.tenantId, auth.tenantId)).orderBy(desc(threePlBills.createdAt)),
    ]);
    const whMap = new Map(whRows.map((w) => [w.id, w.name]));
    res.json(ok(rows.map((r) => ({ ...r, warehouse: whMap.get(r.warehouseId) ?? r.warehouseId }))));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/billing/3pl/:id/advance (PENDING -> INVOICED with generated invoiceNo -> RECONCILED)
billingRouter.post(
  '/3pl/:id/advance',
  requirePermission(Permissions.BILLING_SETTLEMENT_APPROVE),
  async (req, res, next) => {
    try {
      const auth = req.auth!;
      const [bill] = await db
        .select()
        .from(threePlBills)
        .where(and(eq(threePlBills.id, req.params.id), eq(threePlBills.tenantId, auth.tenantId)))
        .limit(1);
      if (!bill) throw new AppError('RESOURCE_NOT_FOUND', '3PL bill not found', [], undefined, 404);

      let nextStatus: string;
      let invoiceNo = bill.invoiceNo;

      if (bill.status === 'PENDING') {
        nextStatus = 'INVOICED';
        invoiceNo = invoiceNo || `INV-3PL-${Date.now().toString().slice(-6)}`;
      } else if (bill.status === 'INVOICED') {
        nextStatus = 'RECONCILED';
      } else {
        throw new AppError('INVALID_STATE_TRANSITION', `3PL bill is already ${bill.status}`, [], undefined, 409);
      }

      const [updated] = await db
        .update(threePlBills)
        .set({ status: nextStatus, invoiceNo })
        .where(eq(threePlBills.id, bill.id))
        .returning();

      await eventBus.publish({
        tenantId: auth.tenantId,
        topic: KafkaTopics.BILLING_FINANCE,
        partitionKey: updated.invoiceNo ?? updated.id,
        eventType: 'billing.3pl.advanced',
        sourceModule: 'BILLING',
        actor: auth.email,
        summary: `3PL bill for ${bill.client} moved to ${nextStatus}${invoiceNo ? ` (${invoiceNo})` : ''}`,
        payload: { billId: bill.id, status: nextStatus, invoiceNo, total: bill.total },
      });

      res.json(ok(updated, `3PL bill advanced to ${nextStatus}`));
    } catch (err) {
      next(err);
    }
  },
);
