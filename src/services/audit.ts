import crypto from 'node:crypto';
import type { Request } from 'express';
import { db } from '../db/index.js';
import { auditLogs } from '../db/schema.js';
import { logJson } from './logger.js';

export type AuditSeverity = 'INFO' | 'SECURITY' | 'GOVERNANCE';

export async function writeAuditLog(params: {
  tenantId: string;
  actorEmail: string;
  actorRole: string;
  impersonatedBy?: string | null;
  action: string;
  target: string;
  severity?: AuditSeverity;
  beforeState?: Record<string, unknown> | null;
  afterState?: Record<string, unknown> | null;
  ipAddress?: string | null;
  requestId?: string | null;
  metadata?: Record<string, unknown>;
  req?: Request;
}) {
  try {
    const id = crypto.randomUUID();
    const reqIp = params.req
      ? (typeof params.req.headers['x-forwarded-for'] === 'string'
          ? params.req.headers['x-forwarded-for'].split(',')[0]?.trim()
          : params.req.socket.remoteAddress) ?? null
      : null;
    const [row] = await db
      .insert(auditLogs)
      .values({
        id,
        tenantId: params.tenantId,
        actorEmail: params.actorEmail,
        actorRole: params.actorRole,
        impersonatedBy: params.impersonatedBy ?? params.req?.auth?.impersonatedBy ?? null,
        action: params.action,
        target: params.target,
        severity: params.severity ?? 'INFO',
        beforeState: params.beforeState ?? null,
        afterState: params.afterState ?? null,
        ipAddress: params.ipAddress ?? reqIp,
        requestId: params.requestId ?? params.req?.requestId ?? null,
        metadata: params.metadata ?? {},
      })
      .returning();
    return row;
  } catch (error) {
    logJson('ERROR', 'audit_log_write_failed', {
      tenantId: params.tenantId,
      action: params.action,
      error: error instanceof Error ? error.message : String(error),
    });
    return null;
  }
}
