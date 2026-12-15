import crypto from 'node:crypto';
import type { Response } from 'express';
import { and, eq, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  domainEvents,
  inventoryBalances,
  notifications,
  orderTimeline,
  processedEvents,
  purchaseOrders,
  salesOrderLines,
  salesOrders,
  stockMovements,
  webhooks,
  workflowRules,
} from '../db/schema.js';
import { KafkaTopics } from '../types/api.js';
import { logJson, metrics } from './logger.js';

export interface DomainEventEnvelope {
  id: string;
  eventId: string;
  tenantId: string;
  topic: string;
  partitionKey: string;
  eventType: string;
  sourceModule: string;
  correlationId?: string;
  actor?: string;
  timestamp: string;
  summary: string;
  payload: Record<string, unknown>;
  status: 'PUBLISHED' | 'REPLAYED' | 'PENDING' | 'DLQ';
}

interface SseClient {
  id: string;
  tenantId: string;
  isSuperAdmin: boolean;
  res: Response;
}

/**
 * SSRF protection: blocks loopback, private RFC1918 ranges, link-local / cloud metadata, and non-HTTP(S) schemes.
 */
export function isSafeWebhookUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
    const host = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, '');
    if (
      host === 'localhost' ||
      host === '127.0.0.1' ||
      host.startsWith('127.') ||
      host === '::1' ||
      host === '0.0.0.0' ||
      host === 'metadata.google.internal' ||
      host.endsWith('.internal') ||
      host.endsWith('.local') ||
      host.startsWith('169.254.') ||
      host.startsWith('10.') ||
      host.startsWith('192.168.') ||
      host.startsWith('fc') ||
      host.startsWith('fd') ||
      host.startsWith('fe80:') ||
      /^172\.(1[6-9]|2\d|3[0-1])\./.test(host)
    ) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

class EventBusService {
  private readonly sseClients = new Map<string, SseClient>();

  registerSseClient(tenantId: string, isSuperAdmin: boolean, res: Response): string {
    const id = crypto.randomUUID();
    this.sseClients.set(id, { id, tenantId, isSuperAdmin, res });
    metrics.sseClientsActive = this.sseClients.size;
    return id;
  }

  removeSseClient(id: string): void {
    this.sseClients.delete(id);
    metrics.sseClientsActive = this.sseClients.size;
  }

  broadcastSse(envelope: DomainEventEnvelope): void {
    const data = `event: ${envelope.eventType}\ndata: ${JSON.stringify(envelope)}\n\n`;
    for (const [id, client] of this.sseClients.entries()) {
      if (client.isSuperAdmin || client.tenantId === envelope.tenantId) {
        try {
          client.res.write(data);
        } catch {
          this.sseClients.delete(id);
        }
      }
    }
    metrics.sseClientsActive = this.sseClients.size;
  }

  private async markConsumerProcessed(eventId: string, consumerGroup: string): Promise<boolean> {
    const inserted = await db
      .insert(processedEvents)
      .values({
        id: crypto.randomUUID(),
        eventId,
        consumerGroup,
      })
      .onConflictDoNothing()
      .returning({ id: processedEvents.id });
    return inserted.length > 0;
  }

  /**
   * Transactional Outbox enqueue + async publish/choreography dispatch.
   */
  async publish(params: {
    tenantId: string;
    topic: string;
    partitionKey: string;
    eventType: string;
    sourceModule: string;
    summary: string;
    correlationId?: string;
    actor?: string;
    payload?: Record<string, unknown>;
  }): Promise<DomainEventEnvelope> {
    const outboxId = crypto.randomUUID();
    const eventId = crypto.randomUUID();
    const timestamp = new Date().toISOString();
    const payload = params.payload ?? {};

    const envelope: DomainEventEnvelope = {
      id: outboxId,
      eventId,
      tenantId: params.tenantId,
      topic: params.topic,
      partitionKey: `${params.tenantId}:${params.partitionKey}`,
      eventType: params.eventType,
      sourceModule: params.sourceModule,
      correlationId: params.correlationId,
      actor: params.actor,
      timestamp,
      summary: params.summary,
      payload,
      status: 'PUBLISHED',
    };

    await db.insert(domainEvents).values({
      id: outboxId,
      eventId,
      tenantId: params.tenantId,
      topic: params.topic,
      partitionKey: envelope.partitionKey,
      eventType: params.eventType,
      sourceModule: params.sourceModule,
      summary: params.summary,
      payload,
      status: 'PENDING',
      attempts: 0,
    });

    // Publish outbox record asynchronously (broadcast SSE, run idempotent consumers, deliver webhooks)
    void this.dispatchOutboxRecord(outboxId, envelope);
    return envelope;
  }

  async replayEvent(tenantId: string, id: string): Promise<DomainEventEnvelope | null> {
    const rows = await db
      .select()
      .from(domainEvents)
      .where(and(eq(domainEvents.id, id), eq(domainEvents.tenantId, tenantId)))
      .limit(1);
    if (rows.length === 0) return null;

    const row = rows[0];
    const envelope: DomainEventEnvelope = {
      id: row.id,
      eventId: row.eventId,
      tenantId: row.tenantId,
      topic: row.topic,
      partitionKey: row.partitionKey,
      eventType: row.eventType,
      sourceModule: row.sourceModule,
      timestamp: new Date().toISOString(),
      summary: `[REPLAY] ${row.summary}`,
      payload: row.payload ?? {},
      status: 'REPLAYED',
    };

    await db
      .update(domainEvents)
      .set({
        status: 'REPLAYED',
        attempts: row.attempts + 1,
        publishedAt: new Date(),
        lastError: null,
      })
      .where(eq(domainEvents.id, row.id));

    metrics.incOutbox(row.topic, 'REPLAYED');
    this.broadcastSse(envelope);
    void this.deliverWebhooks(envelope);
    return envelope;
  }

  async deliverWebhookById(tenantId: string, webhookId: string, sampleEnvelope?: DomainEventEnvelope) {
    const rows = await db
      .select()
      .from(webhooks)
      .where(and(eq(webhooks.id, webhookId), eq(webhooks.tenantId, tenantId)))
      .limit(1);
    if (rows.length === 0) return null;

    const wh = rows[0];
    const envelope: DomainEventEnvelope = sampleEnvelope ?? {
      id: crypto.randomUUID(),
      eventId: crypto.randomUUID(),
      tenantId,
      topic: KafkaTopics.PLATFORM_GOVERNANCE,
      partitionKey: `${tenantId}:${webhookId}`,
      eventType: 'webhook.retry.test',
      sourceModule: 'INTEGRATIONS',
      timestamp: new Date().toISOString(),
      summary: `Manual DLQ retry dispatched for webhook ${wh.name}`,
      payload: { webhookId, retry: true },
      status: 'REPLAYED',
    };

    return this.sendSingleWebhook(wh, envelope);
  }

  private async dispatchOutboxRecord(outboxId: string, envelope: DomainEventEnvelope): Promise<void> {
    let lastErr: unknown = null;
    for (let attempt = 1; attempt <= 3; attempt++) {
      try {
        this.broadcastSse(envelope);
        await this.runChoreographyConsumers(envelope);
        await db
          .update(domainEvents)
          .set({
            status: 'PUBLISHED',
            attempts: attempt,
            publishedAt: new Date(),
            lastError: null,
          })
          .where(eq(domainEvents.id, outboxId));
        metrics.incOutbox(envelope.topic, 'PUBLISHED');
        void this.deliverWebhooks(envelope);
        return;
      } catch (err) {
        lastErr = err;
        logJson('WARN', 'kafka_consumer_retry', {
          eventId: envelope.eventId,
          topic: envelope.topic,
          attempt,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    }

    const msg = lastErr instanceof Error ? lastErr.message : 'Outbox dispatch failure';
    logJson('ERROR', 'kafka_event_routed_to_dlq', {
      eventId: envelope.eventId,
      topic: `${envelope.topic}.dlq`,
      tenantId: envelope.tenantId,
      error: msg,
    });
    metrics.incOutbox(envelope.topic, 'DLQ');
    await db
      .update(domainEvents)
      .set({
        status: 'DLQ',
        attempts: 3,
        lastError: msg,
      })
      .where(eq(domainEvents.id, outboxId))
      .catch(() => {});
  }

  /**
   * Idempotent Kafka Consumer Groups (deduplicated via processed_events(event_id, consumer_group)).
   */
  private async runChoreographyConsumers(envelope: DomainEventEnvelope): Promise<void> {
    // 1. DOM Rebalance Consumer: auto-allocate waiting EXCEPTION orders on stock arrival
    if (
      envelope.eventType === 'ims.inventory.transferred' ||
      envelope.eventType === 'ims.inventory.transfer_in' ||
      envelope.eventType === 'wms.grn.putaway' ||
      envelope.eventType === 'rma.restocked'
    ) {
      if (await this.markConsumerProcessed(envelope.eventId, 'dom-rebalance-consumer')) {
        const warehouseId = String(
          envelope.payload.toWarehouseId || envelope.payload.warehouseId || envelope.payload.toWarehouse || '',
        );
        const sku = String(envelope.payload.sku || '');
        if (warehouseId && sku) {
          await this.autoAllocateBlockedOrders(envelope.tenantId, warehouseId, sku);
        }
      }
    }

    // 2. Inventory Alert Consumer: Auto-Replenishment Draft PO when low stock
    if (envelope.topic === KafkaTopics.IMS_INVENTORY && envelope.eventType === 'ims.inventory.low_stock') {
      if (await this.markConsumerProcessed(envelope.eventId, 'inventory-alert-consumer')) {
        const sku = String(envelope.payload.sku || '');
        const warehouseId = String(envelope.payload.warehouseId || '');
        const reorderPoint = Number(envelope.payload.reorderPoint || 20);
        if (sku && warehouseId) {
          const existingDraft = await db
            .select()
            .from(purchaseOrders)
            .where(
              and(
                eq(purchaseOrders.tenantId, envelope.tenantId),
                eq(purchaseOrders.sku, sku),
                eq(purchaseOrders.status, 'DRAFT'),
              ),
            )
            .limit(1);

          if (existingDraft.length === 0) {
            const poId = crypto.randomUUID();
            const poNumber = `PO-AUTO-${Date.now().toString().slice(-6)}`;
            const qty = Math.max(reorderPoint * 2, 50);
            const unitCost = Number(envelope.payload.unitCost || 45);
            await db.insert(purchaseOrders).values({
              id: poId,
              tenantId: envelope.tenantId,
              poNumber,
              supplier: 'Auto-Replenishment Preferred Vendor',
              warehouseId,
              sku,
              qty,
              itemsCount: 1,
              totalAmount: Number((qty * unitCost).toFixed(2)),
              expectedDate: new Date(Date.now() + 7 * 86400_000).toISOString().slice(0, 10),
              matchStatus: 'PENDING',
              status: 'DRAFT',
            });
            await db.insert(notifications).values({
              id: crypto.randomUUID(),
              tenantId: envelope.tenantId,
              title: `Auto-Replenishment Draft PO ${poNumber}`,
              message: `Low stock detected on ${sku} at ${warehouseId}. Draft PO for ${qty} units awaits approval.`,
              type: 'PO_APPROVAL',
              entityType: 'PURCHASE_ORDER',
              entityId: poId,
              status: 'PENDING',
            });
          }
        }
      }
    }

    // 3. Workflow Automation Consumer: matches tenant PUBLISHED workflow rules
    if (await this.markConsumerProcessed(envelope.eventId, 'workflow-automation-consumer')) {
      const rules = await db
        .select()
        .from(workflowRules)
        .where(
          and(
            eq(workflowRules.tenantId, envelope.tenantId),
            eq(workflowRules.triggerTopic, envelope.topic),
            eq(workflowRules.enabled, true),
          ),
        );
      for (const rule of rules) {
        await db
          .update(workflowRules)
          .set({ executions: sql`${workflowRules.executions} + 1` })
          .where(eq(workflowRules.id, rule.id));

        if (rule.actionType === 'CREATE_ALERT' && envelope.eventType.includes('exception')) {
          await db.insert(notifications).values({
            id: crypto.randomUUID(),
            tenantId: envelope.tenantId,
            title: `Workflow Triggered: ${rule.name}`,
            message: envelope.summary,
            type: 'ALERT',
            entityType: 'WORKFLOW_RULE',
            entityId: rule.id,
            status: 'PENDING',
          });
        }
      }
    }
  }

  /**
   * DOM Auto-Rebalance: allocates waiting EXCEPTION orders at warehouseId when stock arrives.
   */
  private async autoAllocateBlockedOrders(tenantId: string, warehouseId: string, sku: string): Promise<void> {
    const blockedOrders = await db
      .select()
      .from(salesOrders)
      .where(
        and(
          eq(salesOrders.tenantId, tenantId),
          eq(salesOrders.warehouseId, warehouseId),
          eq(salesOrders.status, 'EXCEPTION'),
        ),
      );

    for (const order of blockedOrders) {
      const lines = await db
        .select()
        .from(salesOrderLines)
        .where(and(eq(salesOrderLines.tenantId, tenantId), eq(salesOrderLines.orderId, order.id)));
      if (!lines.some((l) => l.sku === sku)) continue;

      await db.transaction(async (tx) => {
        const balancesToLock: Array<{ line: typeof salesOrderLines.$inferSelect; bal: typeof inventoryBalances.$inferSelect }> = [];
        for (const line of lines) {
          const needed = line.qty - line.allocated;
          if (needed <= 0) continue;
          const [bal] = await tx
            .select()
            .from(inventoryBalances)
            .where(
              and(
                eq(inventoryBalances.tenantId, tenantId),
                eq(inventoryBalances.warehouseId, warehouseId),
                eq(inventoryBalances.sku, line.sku),
              ),
            )
            .limit(1);
          if (!bal || bal.available < needed) {
            return;
          }
          balancesToLock.push({ line, bal });
        }

        for (const { line, bal } of balancesToLock) {
          const needed = line.qty - line.allocated;
          const nextReserved = bal.reserved + needed;
          const nextAvailable = bal.onHand - nextReserved;
          const nextStatus =
            nextAvailable === 0 ? 'OUT_OF_STOCK' : nextAvailable <= bal.reorderPoint ? 'LOW_STOCK' : 'IN_STOCK';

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
            warehouseId,
            movementType: 'ORDER_ALLOC',
            qtyDelta: -needed,
            referenceType: 'SALES_ORDER',
            referenceId: order.orderNumber,
            reason: `DOM auto-allocation for ${order.orderNumber}`,
            actorEmail: 'dom-rebalance-consumer',
          });
        }

        await tx
          .update(salesOrders)
          .set({
            status: 'ALLOCATED',
            exceptionReason: null,
            version: order.version + 1,
            updatedAt: new Date(),
          })
          .where(eq(salesOrders.id, order.id));

        await tx.insert(orderTimeline).values({
          id: crypto.randomUUID(),
          tenantId,
          orderId: order.id,
          eventType: 'DOM_AUTO_ALLOCATED',
          message: `Auto-allocated upon inbound stock arrival (${sku}) at ${warehouseId}`,
          actor: 'DOM Auto-Rebalance Consumer',
        });
      });
    }
  }

  private async deliverWebhooks(envelope: DomainEventEnvelope): Promise<void> {
    const hooks = await db
      .select()
      .from(webhooks)
      .where(and(eq(webhooks.tenantId, envelope.tenantId), eq(webhooks.status, 'ACTIVE')));
    for (const wh of hooks) {
      if (
        wh.events.length === 0 ||
        wh.events.includes('*') ||
        wh.events.includes(envelope.eventType) ||
        wh.events.includes(envelope.topic)
      ) {
        await this.sendSingleWebhook(wh, envelope);
      }
    }
  }

  private async sendSingleWebhook(
    wh: typeof webhooks.$inferSelect,
    envelope: DomainEventEnvelope,
  ): Promise<{ delivered: boolean; statusCode: number; latencyMs: number; signature: string }> {
    const body = JSON.stringify(envelope);
    const signature = crypto.createHmac('sha256', wh.secret).update(body).digest('hex');

    if (!isSafeWebhookUrl(wh.url)) {
      await db
        .update(webhooks)
        .set({
          lastStatusCode: 422,
          latencyMs: 0,
          failureCount: wh.failureCount + 1,
          status: 'FAILED',
          lastDeliveredAt: new Date(),
        })
        .where(eq(webhooks.id, wh.id));
      return { delivered: false, statusCode: 422, latencyMs: 0, signature };
    }

    let statusCode = 200;
    let delivered = false;
    let latencyMs = 0;

    for (let attempt = 1; attempt <= 3; attempt++) {
      const started = Date.now();
      try {
        const controller = new AbortController();
        const timeout = setTimeout(() => controller.abort(), 5000);
        const response = await fetch(wh.url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-Nexus-Event': envelope.eventType,
            'X-Nexus-Delivery': envelope.eventId,
            'X-Nexus-Signature-256': `sha256=${signature}`,
          },
          body,
          signal: controller.signal,
        });
        clearTimeout(timeout);
        latencyMs = Date.now() - started;
        statusCode = response.status;
        delivered = response.ok;
        if (delivered) break;
      } catch {
        latencyMs = Date.now() - started;
        statusCode = 503;
        delivered = false;
      }
    }

    await db
      .update(webhooks)
      .set({
        lastStatusCode: statusCode,
        latencyMs,
        failureCount: delivered ? 0 : wh.failureCount + 1,
        status: delivered ? 'HEALTHY' : 'FAILED',
        lastDeliveredAt: new Date(),
      })
      .where(eq(webhooks.id, wh.id));

    return { delivered, statusCode, latencyMs, signature };
  }
}

export const eventBus = new EventBusService();
