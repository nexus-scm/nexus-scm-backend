import crypto from 'node:crypto';
import type { NextFunction, Request, Response } from 'express';
import { apiError } from '../types/api.js';

declare global {
  namespace Express {
    interface Request {
      requestId: string;
    }
  }
}

const REDACT_KEYS = new Set([
  'password',
  'currentpassword',
  'newpassword',
  'passwordhash',
  'accesstoken',
  'refreshtoken',
  'authorization',
  'x-api-key',
  'apikey',
  'webhooksecret',
  'secret',
  'token',
]);

export function redactSecrets(input: unknown, depth = 0): unknown {
  if (depth > 6 || input === null || input === undefined) return input;
  if (typeof input === 'string') return input;
  if (Array.isArray(input)) return input.map((item) => redactSecrets(item, depth + 1));
  if (typeof input === 'object') {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(input as Record<string, unknown>)) {
      if (REDACT_KEYS.has(k.toLowerCase())) {
        out[k] = '[REDACTED]';
      } else {
        out[k] = redactSecrets(v, depth + 1);
      }
    }
    return out;
  }
  return input;
}

export type LogLevel = 'INFO' | 'WARN' | 'ERROR';

export function logJson(level: LogLevel, message: string, fields: Record<string, unknown> = {}): void {
  const safe = redactSecrets(fields) as Record<string, unknown>;
  const entry = {
    timestamp: new Date().toISOString(),
    level,
    service: 'nexus-scm-api',
    message,
    ...safe,
  };
  const serialized = JSON.stringify(entry);
  if (level === 'ERROR') {
    console.error(serialized);
  } else if (level === 'WARN') {
    console.warn(serialized);
  } else {
    console.log(serialized);
  }
}

// In-process Prometheus metrics registry
export const metrics = {
  httpRequestsTotal: new Map<string, number>(),
  outboxEventsTotal: new Map<string, number>(),
  sseClientsActive: 0,
  startedAt: Date.now(),

  incHttp(method: string, route: string, statusCode: number): void {
    const key = `${method}|${route}|${statusCode}`;
    this.httpRequestsTotal.set(key, (this.httpRequestsTotal.get(key) ?? 0) + 1);
  },

  incOutbox(topic: string, status: string): void {
    const key = `${topic}|${status}`;
    this.outboxEventsTotal.set(key, (this.outboxEventsTotal.get(key) ?? 0) + 1);
  },

  renderPrometheus(): string {
    const lines: string[] = [
      '# HELP nexus_uptime_seconds Process uptime in seconds',
      '# TYPE nexus_uptime_seconds gauge',
      `nexus_uptime_seconds ${((Date.now() - this.startedAt) / 1000).toFixed(2)}`,
      '# HELP nexus_sse_clients_active Active Server-Sent Event connections',
      '# TYPE nexus_sse_clients_active gauge',
      `nexus_sse_clients_active ${this.sseClientsActive}`,
      '# HELP nexus_http_requests_total Total HTTP requests by method, path prefix, and status',
      '# TYPE nexus_http_requests_total counter',
    ];
    for (const [k, count] of this.httpRequestsTotal.entries()) {
      const [method, route, status] = k.split('|');
      lines.push(`nexus_http_requests_total{method="${method}",route="${route}",status="${status}"} ${count}`);
    }
    lines.push('# HELP nexus_outbox_events_total Total transactional outbox events by topic and status');
    lines.push('# TYPE nexus_outbox_events_total counter');
    for (const [k, count] of this.outboxEventsTotal.entries()) {
      const [topic, status] = k.split('|');
      lines.push(`nexus_outbox_events_total{topic="${topic}",status="${status}"} ${count}`);
    }
    return lines.join('\n') + '\n';
  },
};

export function requestContextMiddleware(req: Request, res: Response, next: NextFunction): void {
  const incoming = req.headers['x-request-id'];
  const requestId =
    typeof incoming === 'string' && incoming.trim().length > 0 && incoming.trim().length <= 128
      ? incoming.trim()
      : `req_${crypto.randomUUID().replace(/-/g, '')}`;
  req.requestId = requestId;
  res.setHeader('X-Request-Id', requestId);

  const started = Date.now();
  res.on('finish', () => {
    const durationMs = Date.now() - started;
    const pathPrefix = req.path.split('/').slice(0, 4).join('/') || '/';
    metrics.incHttp(req.method, pathPrefix, res.statusCode);
    const clientIp =
      (typeof req.headers['x-forwarded-for'] === 'string'
        ? req.headers['x-forwarded-for'].split(',')[0]?.trim()
        : undefined) ||
      req.socket.remoteAddress ||
      'unknown';

    if (req.path !== '/health/live' && req.path !== '/metrics') {
      logJson(res.statusCode >= 500 ? 'ERROR' : res.statusCode >= 400 ? 'WARN' : 'INFO', 'http_request', {
        requestId,
        tenantId: req.auth?.tenantId ?? null,
        userId: req.auth?.userId ?? null,
        impersonatedBy: req.auth?.impersonatedBy ?? null,
        method: req.method,
        path: req.originalUrl,
        statusCode: res.statusCode,
        durationMs,
        clientIp,
      });
    }
  });
  next();
}

// Sliding-window rate limiter (in-memory, Redis-backed in multi-instance clusters)
interface RateBucket {
  timestamps: number[];
}

export function createRateLimiter(options: { windowMs: number; maxRequests: number; keyPrefix: string }) {
  const buckets = new Map<string, RateBucket>();

  return (req: Request, res: Response, next: NextFunction): void => {
    if (req.path === '/health/live' || req.path === '/health/ready' || req.path === '/metrics') {
      next();
      return;
    }
    const ip =
      (typeof req.headers['x-forwarded-for'] === 'string'
        ? req.headers['x-forwarded-for'].split(',')[0]?.trim()
        : undefined) ||
      req.socket.remoteAddress ||
      'local';
    const key = `${options.keyPrefix}:${req.auth?.tenantId ?? ip}`;
    const now = Date.now();
    const cutoff = now - options.windowMs;
    let bucket = buckets.get(key);
    if (!bucket) {
      bucket = { timestamps: [] };
      buckets.set(key, bucket);
    }
    bucket.timestamps = bucket.timestamps.filter((ts) => ts > cutoff);
    if (bucket.timestamps.length >= options.maxRequests) {
      const oldest = bucket.timestamps[0] ?? now;
      const retryAfterSec = Math.max(1, Math.ceil((oldest + options.windowMs - now) / 1000));
      res.setHeader('Retry-After', String(retryAfterSec));
      res
        .status(429)
        .json(
          apiError(
            'RATE_LIMIT_EXCEEDED',
            `Rate limit exceeded. Retry after ${retryAfterSec}s.`,
            [],
            undefined,
            req.requestId,
          ),
        );
      return;
    }
    bucket.timestamps.push(now);
    next();
  };
}
