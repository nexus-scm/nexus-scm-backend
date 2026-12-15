import crypto from 'node:crypto';
import { Router } from 'express';
import { and, desc, eq } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  apiKeys,
  domainEvents,
  inventoryBalances,
  notifications,
  purchaseOrders,
  salesOrders,
  shipments,
  warehouses,
  webhooks,
  workflowGraphs,
  workflowRules,
} from '../db/schema.js';
import {
  requireActiveTenant,
  requireAuth,
  requireModule,
  requirePermission,
  sha256,
} from '../middleware/auth.js';
import { writeAuditLog } from '../services/audit.js';
import { eventBus, isSafeWebhookUrl } from '../services/eventBus.js';
import { AppError, KafkaTopics, Modules, Permissions, ok, paginate } from '../types/api.js';

export const workflowsRouter = Router();
export const copilotRouter = Router();
export const integrationsRouter = Router();
export const eventsStreamRouter = Router();

// ---------- WORKFLOW DAG VALIDATOR (Kahn's Topological Sort) ----------

interface DagNode {
  id: string;
  type: string;
  title?: string;
  subtitle?: string;
  config?: Record<string, unknown>;
  x?: number;
  y?: number;
}
interface DagEdge {
  id?: string;
  from: string;
  to: string;
  label?: string;
}

function validateAndSortDag(nodes: DagNode[], edges: DagEdge[]): DagNode[] {
  const triggerCount = nodes.filter((n) => n.type === 'TRIGGER').length;
  if (triggerCount < 1) {
    throw new AppError('VALIDATION_ERROR', 'Workflow DAG requires at least one TRIGGER node', [], { nodes: 'Need >= 1 TRIGGER' }, 400);
  }

  const nodeMap = new Map(nodes.map((n) => [n.id, n]));
  const inDegree = new Map<string, number>();
  const adj = new Map<string, string[]>();

  for (const n of nodes) {
    inDegree.set(n.id, 0);
    adj.set(n.id, []);
  }

  for (const e of edges) {
    if (!nodeMap.has(e.from) || !nodeMap.has(e.to)) continue;
    adj.get(e.from)!.push(e.to);
    inDegree.set(e.to, (inDegree.get(e.to) ?? 0) + 1);
  }

  const queue: string[] = [];
  for (const [id, deg] of inDegree.entries()) {
    if (deg === 0) queue.push(id);
  }

  const sorted: DagNode[] = [];
  while (queue.length > 0) {
    const curr = queue.shift()!;
    sorted.push(nodeMap.get(curr)!);
    for (const next of adj.get(curr) ?? []) {
      const nextDeg = (inDegree.get(next) ?? 1) - 1;
      inDegree.set(next, nextDeg);
      if (nextDeg === 0) queue.push(next);
    }
  }

  if (sorted.length !== nodes.length) {
    throw new AppError(
      'WORKFLOW_CYCLE_DETECTED',
      'Workflow graph contains a cycle and cannot be saved or executed',
      [`nodeCount: ${nodes.length}`, `acyclicResolved: ${sorted.length}`],
      undefined,
      422,
    );
  }

  return sorted;
}

// ---------- VISUAL WORKFLOW ENGINE (/api/v1/workflows/*) [Module: WORKFLOWS] ----------

workflowsRouter.use(requireAuth, requireModule(Modules.WORKFLOWS));

workflowsRouter.get('/graph', async (req, res, next) => {
  try {
    const [graph] = await db
      .select()
      .from(workflowGraphs)
      .where(eq(workflowGraphs.tenantId, req.auth!.tenantId))
      .limit(1);

    if (!graph) {
      res.json(
        ok({
          version: 'v1.0',
          versionNumber: 1,
          nodes: [],
          edges: [],
          published: false,
        }),
      );
      return;
    }

    res.json(
      ok({
        id: graph.id,
        version: `v2.${graph.version}`,
        versionNumber: graph.version,
        nodes: graph.nodes,
        edges: graph.edges,
        published: graph.published,
        updatedAt: graph.updatedAt,
      }),
    );
  } catch (err) {
    next(err);
  }
});

workflowsRouter.put('/graph', requirePermission(Permissions.WORKFLOW_MANAGE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const nodes: DagNode[] = Array.isArray(req.body?.nodes) ? req.body.nodes : [];
    const edges: DagEdge[] = Array.isArray(req.body?.edges) ? req.body.edges : [];
    const published = req.body?.published !== undefined ? Boolean(req.body.published) : true;

    validateAndSortDag(nodes, edges);

    const [existing] = await db
      .select()
      .from(workflowGraphs)
      .where(eq(workflowGraphs.tenantId, auth.tenantId))
      .limit(1);

    let saved;
    if (existing) {
      [saved] = await db
        .update(workflowGraphs)
        .set({
          nodes: nodes as unknown as Array<Record<string, unknown>>,
          edges: edges as unknown as Array<Record<string, unknown>>,
          version: existing.version + 1,
          published,
          updatedAt: new Date(),
        })
        .where(eq(workflowGraphs.id, existing.id))
        .returning();
    } else {
      [saved] = await db
        .insert(workflowGraphs)
        .values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          nodes: nodes as unknown as Array<Record<string, unknown>>,
          edges: edges as unknown as Array<Record<string, unknown>>,
          version: 1,
          published,
        })
        .returning();
    }

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.WORKFLOW_AUTOMATION,
      partitionKey: saved.id,
      eventType: 'workflow.graph.published',
      sourceModule: 'WORKFLOW',
      actor: auth.email,
      summary: `Workflow DAG updated to v2.${saved.version} (${nodes.length} nodes, ${edges.length} edges)`,
      payload: { version: `v2.${saved.version}`, nodeCount: nodes.length, edgeCount: edges.length },
    });

    res.json(
      ok(
        {
          id: saved.id,
          version: `v2.${saved.version}`,
          versionNumber: saved.version,
          nodes: saved.nodes,
          edges: saved.edges,
          published: saved.published,
        },
        `Workflow DAG saved as v2.${saved.version}`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/workflows/graph/simulate (dry-run topological trace)
workflowsRouter.post('/graph/simulate', async (req, res, next) => {
  try {
    const auth = req.auth!;
    let nodes: DagNode[] = Array.isArray(req.body?.nodes) ? req.body.nodes : [];
    let edges: DagEdge[] = Array.isArray(req.body?.edges) ? req.body.edges : [];

    if (nodes.length === 0) {
      const [graph] = await db
        .select()
        .from(workflowGraphs)
        .where(eq(workflowGraphs.tenantId, auth.tenantId))
        .limit(1);
      if (graph) {
        nodes = graph.nodes as unknown as DagNode[];
        edges = graph.edges as unknown as DagEdge[];
      }
    }

    const sorted = validateAndSortDag(nodes, edges);
    const trace = sorted.map((node, idx) => ({
      step: idx + 1,
      nodeId: node.id,
      type: node.type,
      title: node.title || node.id,
      status: 'SIMULATED_OK',
      latencyMs: 12 + idx * 7,
    }));

    res.json(ok({ acyclic: true, stepsExecuted: trace.length, trace }, 'Workflow DAG simulation completed'));
  } catch (err) {
    next(err);
  }
});

workflowsRouter.get('/rules', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(workflowRules)
      .where(eq(workflowRules.tenantId, req.auth!.tenantId))
      .orderBy(desc(workflowRules.createdAt));

    res.json(
      ok(
        rows.map((r) => ({
          id: r.id,
          name: r.name,
          trigger: r.triggerTopic,
          triggerTopic: r.triggerTopic,
          condition: r.conditionExpr,
          action: r.actionType,
          actionConfig: r.actionConfig,
          executions: r.executions,
          enabled: r.enabled,
          status: r.enabled ? 'PUBLISHED' : 'PAUSED',
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
});

workflowsRouter.patch('/rules/:id/toggle', requirePermission(Permissions.WORKFLOW_MANAGE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [rule] = await db
      .select()
      .from(workflowRules)
      .where(and(eq(workflowRules.id, req.params.id), eq(workflowRules.tenantId, auth.tenantId)))
      .limit(1);
    if (!rule) throw new AppError('RESOURCE_NOT_FOUND', 'Workflow rule not found', [], undefined, 404);

    const [updated] = await db
      .update(workflowRules)
      .set({ enabled: !rule.enabled })
      .where(eq(workflowRules.id, rule.id))
      .returning();

    res.json(
      ok(
        {
          id: updated.id,
          name: updated.name,
          enabled: updated.enabled,
          status: updated.enabled ? 'PUBLISHED' : 'PAUSED',
          executions: updated.executions,
        },
        `Workflow rule ${updated.enabled ? 'published' : 'paused'}`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// ---------- NEXUS AI COPILOT (/api/v1/copilot/*) [Module: AI_COPILOT] ----------

copilotRouter.use(requireAuth, requireModule(Modules.AI_COPILOT));

copilotRouter.post('/query', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const prompt = String(req.body?.prompt || '').trim();
    if (!prompt) {
      throw new AppError('VALIDATION_ERROR', 'prompt is required', [], { prompt: 'Required' }, 400);
    }

    const [orders, inv, shipRows, whRows] = await Promise.all([
      db.select().from(salesOrders).where(eq(salesOrders.tenantId, auth.tenantId)),
      db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId)),
      db.select().from(shipments).where(eq(shipments.tenantId, auth.tenantId)),
      db.select().from(warehouses).where(eq(warehouses.tenantId, auth.tenantId)),
    ]);

    const exceptions = orders.filter((o) => o.status === 'EXCEPTION');
    const lowStock = inv.filter((i) => i.available <= i.reorderPoint);
    const ndrs = shipRows.filter((s) => s.status === 'NDR');
    const highUtilWh = whRows.filter((w) => w.utilizationPct >= 80);

    const actions = [];
    if (exceptions.length > 0) {
      actions.push({
        type: 'REBALANCE',
        label: `Auto-Rebalance ${exceptions.length} Exception Orders`,
        summary: `Reroute ${exceptions.map((e) => e.orderNumber).slice(0, 3).join(', ')} to DCs with available stock`,
        targetIds: exceptions.map((e) => e.id),
      });
    }
    if (lowStock.length > 0) {
      actions.push({
        type: 'DRAFT_PO',
        label: `Draft Replenishment POs (${lowStock.length} Low-Stock SKUs)`,
        summary: `Create draft POs for ${lowStock.map((l) => l.sku).slice(0, 3).join(', ')}`,
        targetIds: lowStock.map((l) => l.id),
      });
    }
    if (ndrs.length > 0) {
      actions.push({
        type: 'REATTEMPT_NDR',
        label: `Trigger Carrier Reattempt (${ndrs.length} NDR Shipments)`,
        summary: `Schedule next-day delivery reattempt for ${ndrs.map((n) => n.awb).slice(0, 3).join(', ')}`,
        targetIds: ndrs.map((n) => n.id),
      });
    }

    res.json(
      ok({
        prompt,
        summary: `Live Control Tower telemetry for ${auth.tenant.name}: ${exceptions.length} EXCEPTION orders, ${lowStock.length} low-stock SKUs, ${ndrs.length} active NDR shipments, and ${highUtilWh.length} warehouses above 80% utilization.`,
        insights: [
          { metric: 'Exception Orders', value: exceptions.length, severity: exceptions.length > 0 ? 'HIGH' : 'OK' },
          { metric: 'Low Stock SKUs', value: lowStock.length, severity: lowStock.length > 0 ? 'MEDIUM' : 'OK' },
          { metric: 'Active NDRs', value: ndrs.length, severity: ndrs.length > 0 ? 'MEDIUM' : 'OK' },
          { metric: 'High-Util DCs (>=80%)', value: highUtilWh.length, severity: highUtilWh.length > 0 ? 'MEDIUM' : 'OK' },
        ],
        actions,
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/copilot/execute { actionType: 'REBALANCE'|'DRAFT_PO'|'REATTEMPT_NDR', targetIds? }
copilotRouter.post('/execute', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const actionType = String(req.body?.actionType || '').toUpperCase();
    const targetIds: string[] = Array.isArray(req.body?.targetIds) ? req.body.targetIds : [];

    if (actionType === 'REBALANCE') {
      if (!auth.superAdmin && !auth.permissions.includes(Permissions.OMS_ORDER_SPLIT)) {
        throw new AppError('PERMISSION_DENIED', 'Requires OMS.ORDER.SPLIT permission', [], undefined, 403);
      }
      const exOrders = await db
        .select()
        .from(salesOrders)
        .where(and(eq(salesOrders.tenantId, auth.tenantId), eq(salesOrders.status, 'EXCEPTION')));
      const chosen = targetIds.length > 0 ? exOrders.filter((o) => targetIds.includes(o.id)) : exOrders;

      await writeAuditLog({
        tenantId: auth.tenantId,
        actorEmail: auth.email,
        actorRole: auth.role,
        action: 'COPILOT_REBALANCE_EXECUTED',
        target: `${chosen.length} orders`,
        severity: 'INFO',
        req,
      });

      res.json(ok({ actionType, affectedCount: chosen.length, orderNumbers: chosen.map((c) => c.orderNumber) }, 'Copilot rebalance action executed'));
      return;
    }

    if (actionType === 'DRAFT_PO') {
      if (!auth.superAdmin && !auth.permissions.includes(Permissions.OMS_ORDER_CREATE)) {
        throw new AppError('PERMISSION_DENIED', 'Requires OMS.ORDER.CREATE permission', [], undefined, 403);
      }
      const inv = await db.select().from(inventoryBalances).where(eq(inventoryBalances.tenantId, auth.tenantId));
      const targets = inv.filter((i) => i.available <= i.reorderPoint && (targetIds.length === 0 || targetIds.includes(i.id)));
      const createdPoNumbers: string[] = [];

      for (const item of targets.slice(0, 5)) {
        const poNumber = `PO-AI-${Date.now().toString().slice(-5)}-${Math.floor(Math.random() * 90 + 10)}`;
        const qty = Math.max(item.reorderPoint * 2, 40);
        const poId = crypto.randomUUID();
        await db.insert(purchaseOrders).values({
          id: poId,
          tenantId: auth.tenantId,
          poNumber,
          supplier: 'Copilot Recommended Vendor',
          warehouseId: item.warehouseId,
          sku: item.sku,
          qty,
          itemsCount: 1,
          totalAmount: Number((qty * item.unitCost).toFixed(2)),
          expectedDate: new Date(Date.now() + 7 * 86400_000).toISOString().slice(0, 10),
          matchStatus: 'PENDING',
          status: 'DRAFT',
        });
        await db.insert(notifications).values({
          id: crypto.randomUUID(),
          tenantId: auth.tenantId,
          title: `Copilot Draft PO ${poNumber}`,
          message: `Replenish ${qty} units of ${item.sku}.`,
          type: 'PO_APPROVAL',
          entityType: 'PURCHASE_ORDER',
          entityId: poId,
          status: 'PENDING',
        });
        createdPoNumbers.push(poNumber);
      }

      await writeAuditLog({
        tenantId: auth.tenantId,
        actorEmail: auth.email,
        actorRole: auth.role,
        action: 'COPILOT_DRAFT_PO_EXECUTED',
        target: createdPoNumbers.join(', '),
        severity: 'INFO',
        req,
      });

      res.status(201).json(ok({ actionType, createdPoNumbers }, `Drafted ${createdPoNumbers.length} POs via Copilot`));
      return;
    }

    if (actionType === 'REATTEMPT_NDR') {
      if (!auth.superAdmin && !auth.permissions.includes(Permissions.TMS_DISPATCH)) {
        throw new AppError('PERMISSION_DENIED', 'Requires TMS.DISPATCH permission', [], undefined, 403);
      }
      const ndrs = await db
        .select()
        .from(shipments)
        .where(and(eq(shipments.tenantId, auth.tenantId), eq(shipments.status, 'NDR')));
      const targets = targetIds.length > 0 ? ndrs.filter((n) => targetIds.includes(n.id)) : ndrs;

      for (const s of targets) {
        await db
          .update(shipments)
          .set({ status: 'IN_TRANSIT', attempts: s.attempts + 1 })
          .where(eq(shipments.id, s.id));
      }

      await writeAuditLog({
        tenantId: auth.tenantId,
        actorEmail: auth.email,
        actorRole: auth.role,
        action: 'COPILOT_NDR_REATTEMPT_EXECUTED',
        target: targets.map((t) => t.awb).join(', '),
        severity: 'INFO',
        req,
      });

      res.json(ok({ actionType, reattemptedAwbs: targets.map((t) => t.awb) }, `Scheduled reattempt for ${targets.length} NDR shipments`));
      return;
    }

    throw new AppError('VALIDATION_ERROR', 'actionType must be REBALANCE, DRAFT_PO, or REATTEMPT_NDR', [], undefined, 400);
  } catch (err) {
    next(err);
  }
});

// ---------- INTEGRATION HUB: KAFKA OUTBOX, WEBHOOKS & API CREDENTIALS (/api/v1/integrations/*) ----------

integrationsRouter.use(requireAuth, requireActiveTenant);

// GET /api/v1/integrations/events?topic=&sourceModule=&page=&size=
integrationsRouter.get('/events', async (req, res, next) => {
  try {
    const topic = String(req.query['topic'] || '').trim();
    const sourceModule = String(req.query['sourceModule'] || '').toUpperCase();
    const page = Math.max(0, Number.parseInt(String(req.query['page'] || '0'), 10) || 0);
    const size = Math.min(200, Math.max(1, Number.parseInt(String(req.query['size'] || '25'), 10) || 25));

    let rows = await db
      .select()
      .from(domainEvents)
      .where(eq(domainEvents.tenantId, req.auth!.tenantId))
      .orderBy(desc(domainEvents.createdAt));

    if (topic) rows = rows.filter((e) => e.topic === topic);
    if (sourceModule && sourceModule !== 'ALL') rows = rows.filter((e) => e.sourceModule.toUpperCase() === sourceModule);

    const mapped = rows.map((e) => ({
      id: e.id,
      eventId: e.eventId,
      topic: e.topic,
      partitionKey: e.partitionKey,
      eventType: e.eventType,
      timestamp: e.createdAt.toISOString(),
      sourceModule: e.sourceModule,
      summary: e.summary,
      payload: e.payload,
      status: e.status,
      attempts: e.attempts,
      lastError: e.lastError,
    }));

    res.json(ok(paginate(mapped.slice(page * size, (page + 1) * size), page, size, mapped.length)));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/integrations/events/:id/replay (permission: TENANT.SETTINGS.MANAGE)
integrationsRouter.post('/events/:id/replay', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), async (req, res, next) => {
  try {
    const replayed = await eventBus.replayEvent(req.auth!.tenantId, req.params.id);
    if (!replayed) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Domain event not found', [], undefined, 404);
    }
    res.json(ok(replayed, 'Domain event replayed to Kafka topic'));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/integrations/webhooks
integrationsRouter.get('/webhooks', async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(webhooks)
      .where(eq(webhooks.tenantId, req.auth!.tenantId))
      .orderBy(desc(webhooks.createdAt));

    res.json(
      ok(
        rows.map((w) => ({
          id: w.id,
          name: w.name,
          event: w.events[0] ?? '*',
          events: w.events,
          url: w.url,
          latencyMs: w.latencyMs,
          lastDelivery: w.lastDeliveredAt ? w.lastDeliveredAt.toISOString() : null,
          lastStatusCode: w.lastStatusCode,
          failureCount: w.failureCount,
          status: w.status === 'ACTIVE' ? 'HEALTHY' : w.status === 'FAILING' ? 'FAILED' : w.status,
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/integrations/webhooks (SSRF blocklist -> 422 WEBHOOK_SSRF_BLOCKED)
integrationsRouter.post('/webhooks', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), async (req, res, next) => {
  try {
    const auth = req.auth!;
    const name = String(req.body?.name || '').trim();
    const url = String(req.body?.url || '').trim();
    const events: string[] = Array.isArray(req.body?.events)
      ? req.body.events
      : typeof req.body?.event === 'string' && req.body.event.trim()
        ? [req.body.event.trim()]
        : ['*'];

    if (!name || !url) {
      throw new AppError('VALIDATION_ERROR', 'name and url are required', [], undefined, 400);
    }

    if (!isSafeWebhookUrl(url)) {
      throw new AppError(
        'WEBHOOK_SSRF_BLOCKED',
        'Webhook URL points to a blocked private, loopback, or internal network address',
        [`url: ${url}`],
        { url: 'Blocked private or internal network URL' },
        422,
      );
    }

    const secret = `whsec_${crypto.randomBytes(24).toString('hex')}`;
    const [created] = await db
      .insert(webhooks)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        name,
        url,
        events,
        secret,
        status: 'ACTIVE',
        latencyMs: 0,
      })
      .returning();

    res.status(201).json(
      ok(
        {
          id: created.id,
          name: created.name,
          event: created.events[0] ?? '*',
          events: created.events,
          url: created.url,
          signingSecret: secret,
          latencyMs: 0,
          status: 'HEALTHY',
        },
        'Webhook registered (store signingSecret securely; it will not be shown again)',
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/integrations/webhooks/:id/retry
integrationsRouter.post('/webhooks/:id/retry', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), async (req, res, next) => {
  try {
    const result = await eventBus.deliverWebhookById(req.auth!.tenantId, req.params.id);
    if (!result) throw new AppError('RESOURCE_NOT_FOUND', 'Webhook not found', [], undefined, 404);
    res.json(ok(result, result.delivered ? 'Webhook retry succeeded' : 'Webhook retry attempted'));
  } catch (err) {
    next(err);
  }
});

// API CREDENTIALS (/integrations/credentials AND /integrations/api-keys)
const listCredentialsHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const rows = await db
      .select()
      .from(apiKeys)
      .where(eq(apiKeys.tenantId, req.auth!.tenantId))
      .orderBy(desc(apiKeys.createdAt));

    res.json(
      ok(
        rows.map((k) => ({
          id: k.id,
          label: k.name,
          name: k.name,
          prefix: k.keyPrefix,
          scopes: k.scopes,
          created: k.createdAt.toISOString(),
          lastUsedAt: k.lastUsedAt ? k.lastUsedAt.toISOString() : null,
          status: k.revoked ? 'REVOKED' : 'ACTIVE',
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
};

const createCredentialHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const label = String(req.body?.label || req.body?.name || '').trim();
    const scopes: string[] = Array.isArray(req.body?.scopes)
      ? req.body.scopes
      : typeof req.body?.scopes === 'string'
        ? req.body.scopes.split(',').map((s: string) => s.trim()).filter(Boolean)
        : ['*'];
    if (!label) throw new AppError('VALIDATION_ERROR', 'label is required', [], { label: 'Required' }, 400);

    const rawKey = `nx_live_${crypto.randomBytes(24).toString('hex')}`;
    const prefix = rawKey.slice(0, 16) + '...';

    const [created] = await db
      .insert(apiKeys)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        name: label,
        keyPrefix: prefix,
        keyHash: sha256(rawKey),
        scopes,
        revoked: false,
      })
      .returning();

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'API_KEY_CREATED',
      target: `${label} (${prefix})`,
      severity: 'SECURITY',
      req,
    });

    res.status(201).json(
      ok(
        {
          id: created.id,
          label: created.name,
          prefix: created.keyPrefix,
          apiKey: rawKey,
          scopes: created.scopes,
          created: created.createdAt.toISOString(),
          status: 'ACTIVE',
        },
        'API key generated (copy now; raw key will not be displayed again)',
      ),
    );
  } catch (err) {
    next(err);
  }
};

const revokeCredentialHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const [updated] = await db
      .update(apiKeys)
      .set({ revoked: true })
      .where(and(eq(apiKeys.id, String(req.params.id)), eq(apiKeys.tenantId, auth.tenantId)))
      .returning();
    if (!updated) throw new AppError('RESOURCE_NOT_FOUND', 'API credential not found', [], undefined, 404);

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'API_KEY_REVOKED',
      target: `${updated.name} (${updated.keyPrefix})`,
      severity: 'SECURITY',
      req,
    });

    res.json(ok({ id: updated.id, status: 'REVOKED' }, 'API credential revoked'));
  } catch (err) {
    next(err);
  }
};

integrationsRouter.get('/credentials', listCredentialsHandler);
integrationsRouter.post('/credentials', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), createCredentialHandler);
integrationsRouter.post('/credentials/:id/revoke', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), revokeCredentialHandler);
// Legacy aliases
integrationsRouter.get('/api-keys', listCredentialsHandler);
integrationsRouter.post('/api-keys', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), createCredentialHandler);
integrationsRouter.post('/api-keys/:id/revoke', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), revokeCredentialHandler);

// ---------- SERVER-SENT EVENTS STREAM (GET /api/v1/events/stream) ----------

eventsStreamRouter.get('/stream', requireAuth, requireActiveTenant, (req, res) => {
  const auth = req.auth!;
  res.setHeader('Content-Type', 'text/event-stream');
  res.setHeader('Cache-Control', 'no-cache');
  res.setHeader('Connection', 'keep-alive');
  res.flushHeaders?.();

  const clientId = eventBus.registerSseClient(auth.tenantId, auth.superAdmin, res);
  res.write(
    `event: connected\ndata: ${JSON.stringify({ clientId, tenantId: auth.tenantId, timestamp: new Date().toISOString() })}\n\n`,
  );

  const heartbeat = setInterval(() => {
    try {
      res.write(`: heartbeat ${Date.now()}\n\n`);
    } catch {
      clearInterval(heartbeat);
      eventBus.removeSseClient(clientId);
    }
  }, 20_000);

  req.on('close', () => {
    clearInterval(heartbeat);
    eventBus.removeSseClient(clientId);
  });
});
