import crypto from 'node:crypto';
import type { NextFunction, Request, Response } from 'express';
import { and, eq } from 'drizzle-orm';
import { db } from '../db/index.js';
import { idempotencyKeys } from '../db/schema.js';
import { apiError } from '../types/api.js';

interface CacheEntry<T> {
  value: T;
  expiresAt: number;
}

/**
 * Fast ATP, RBAC, suspended-tenant set, and token-blacklist cache layer.
 * Uses in-process TTL cache inside Cloud SQL single-node preview and pairs with Redis 7 in Docker Compose.
 */
class CacheService {
  private readonly store = new Map<string, CacheEntry<unknown>>();
  private readonly suspendedTenants = new Set<string>();

  get<T>(key: string): T | null {
    const entry = this.store.get(key);
    if (!entry) return null;
    if (Date.now() > entry.expiresAt) {
      this.store.delete(key);
      return null;
    }
    return entry.value as T;
  }

  set<T>(key: string, value: T, ttlSeconds = 60): void {
    this.store.set(key, {
      value,
      expiresAt: Date.now() + ttlSeconds * 1000,
    });
  }

  del(key: string): void {
    this.store.delete(key);
  }

  invalidatePrefix(prefix: string): void {
    for (const key of this.store.keys()) {
      if (key.startsWith(prefix)) {
        this.store.delete(key);
      }
    }
  }

  blacklistToken(tokenHash: string, ttlSeconds = 3600): void {
    this.set(`blacklist:${tokenHash}`, true, ttlSeconds);
  }

  isTokenBlacklisted(tokenHash: string): boolean {
    return this.get<boolean>(`blacklist:${tokenHash}`) === true;
  }

  markTenantSuspended(tenantId: string): void {
    this.suspendedTenants.add(tenantId);
  }

  markTenantActive(tenantId: string): void {
    this.suspendedTenants.delete(tenantId);
  }

  isTenantSuspended(tenantId: string): boolean {
    return this.suspendedTenants.has(tenantId);
  }

  getRbacPermissions(tenantId: string, role: string): string[] | null {
    return this.get<string[]>(`rbac:${tenantId}:${role}`);
  }

  setRbacPermissions(tenantId: string, role: string, permissions: string[]): void {
    this.set(`rbac:${tenantId}:${role}`, permissions, 300);
  }

  invalidateTenantRbac(tenantId: string): void {
    this.invalidatePrefix(`rbac:${tenantId}:`);
  }

  setAtpCache(tenantId: string, sku: string, warehouseId: string, available: number): void {
    this.set(`atp:${tenantId}:${warehouseId}:${sku}`, available, 30);
  }

  getAtpCache(tenantId: string, sku: string, warehouseId: string): number | null {
    return this.get<number>(`atp:${tenantId}:${warehouseId}:${sku}`);
  }
}

export const cache = new CacheService();

/**
 * Idempotency-Key deduplication middleware (24h TTL in cache + PostgreSQL idempotency_keys).
 */
export function idempotencyMiddleware(req: Request, res: Response, next: NextFunction): void {
  if (!['POST', 'PUT', 'PATCH'].includes(req.method)) {
    next();
    return;
  }
  const rawKey = req.headers['idempotency-key'];
  const key = typeof rawKey === 'string' ? rawKey.trim() : '';
  if (!key || !req.auth) {
    next();
    return;
  }

  const tenantId = req.auth.tenantId;
  const cacheKey = `idem:${tenantId}:${key}`;
  const cached = cache.get<{ method: string; path: string; statusCode: number; body: unknown }>(cacheKey);
  if (cached) {
    if (cached.method !== req.method || cached.path !== req.originalUrl) {
      res
        .status(409)
        .json(
          apiError(
            'IDEMPOTENCY_KEY_CONFLICT',
            'Idempotency-Key was already used for a different endpoint',
            [],
            undefined,
            req.requestId,
          ),
        );
      return;
    }
    res.setHeader('X-Idempotent-Replay', 'true');
    res.status(cached.statusCode).json(cached.body);
    return;
  }

  db.select()
    .from(idempotencyKeys)
    .where(and(eq(idempotencyKeys.tenantId, tenantId), eq(idempotencyKeys.idempotencyKey, key)))
    .limit(1)
    .then((rows) => {
      if (rows.length > 0) {
        const hit = rows[0];
        if (hit.method !== req.method || hit.path !== req.originalUrl) {
          res
            .status(409)
            .json(
              apiError(
                'IDEMPOTENCY_KEY_CONFLICT',
                'Idempotency-Key was already used for a different endpoint',
                [],
                undefined,
                req.requestId,
              ),
            );
          return;
        }
        cache.set(cacheKey, { method: hit.method, path: hit.path, statusCode: hit.statusCode, body: hit.responseBody }, 86400);
        res.setHeader('X-Idempotent-Replay', 'true');
        res.status(hit.statusCode).json(hit.responseBody);
        return;
      }

      const originalJson = res.json.bind(res);
      res.json = ((body: unknown) => {
        const statusCode = res.statusCode || 200;
        if (statusCode < 500) {
          cache.set(cacheKey, { method: req.method, path: req.originalUrl, statusCode, body }, 86400);
          db.insert(idempotencyKeys)
            .values({
              id: crypto.randomUUID(),
              tenantId,
              idempotencyKey: key,
              method: req.method,
              path: req.originalUrl,
              statusCode,
              responseBody: body,
            })
            .onConflictDoNothing()
            .catch(() => {});
        }
        return originalJson(body);
      }) as Response['json'];

      next();
    })
    .catch(() => {
      next();
    });
}
