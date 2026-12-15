import 'dotenv/config';
import cors from 'cors';
import express from 'express';
import { pool } from './db/index.js';
import { buildOpenApiSpec, buildSwaggerUiHtml } from './docs/openapi.js';
import { errorHandler } from './middleware/auth.js';
import { analyticsRouter } from './routes/analytics.js';
import { authRouter } from './routes/auth.js';
import { copilotRouter, eventsStreamRouter, integrationsRouter, workflowsRouter } from './routes/automation.js';
import { billingRouter } from './routes/billing.js';
import { catalogRouter, customersRouter, returnsRouter, storeOpsRouter } from './routes/commerce.js';
import { inventoryRouter } from './routes/inventory.js';
import { logisticsRouter, procurementRouter, suppliersRouter } from './routes/logistics.js';
import { ordersRouter } from './routes/orders.js';
import { platformRouter } from './routes/platform.js';
import { tenantAdminRouter } from './routes/tenantAdmin.js';
import { warehousesRouter, wmsRouter } from './routes/warehouses.js';
import { createRateLimiter, logJson, metrics, requestContextMiddleware } from './services/logger.js';
import { apiError, ok } from './types/api.js';

export const app = express();

// Trust reverse proxy headers inside AI Studio / Cloud Run / Kubernetes
app.set('trust proxy', 1);

const allowedOrigins = (process.env['ALLOWED_ORIGINS'] || '*')
  .split(',')
  .map((o) => o.trim())
  .filter(Boolean);

app.use(
  cors({
    origin: allowedOrigins.includes('*') ? true : allowedOrigins,
    credentials: true,
    allowedHeaders: [
      'Authorization',
      'Content-Type',
      'X-Tenant-Id',
      'X-Request-Id',
      'Idempotency-Key',
      'X-API-Key',
    ],
    exposedHeaders: ['X-Request-Id', 'Content-Disposition', 'X-Idempotent-Replay'],
  }),
);

app.use(express.json({ limit: '10mb' }));
app.use(express.text({ type: 'text/csv', limit: '10mb' }));
app.use(requestContextMiddleware);
app.use(createRateLimiter({ windowMs: 60_000, maxRequests: 600, keyPrefix: 'global' }));

// ---------- PROBES, METRICS & OPENAPI 3.1 / SWAGGER UI ----------

app.get('/health/live', (_req, res) => {
  res.json(ok({ status: 'LIVE', service: 'nexus-scm-api', uptimeSec: Math.round(process.uptime()) }));
});

app.get('/health/ready', async (req, res) => {
  try {
    const start = Date.now();
    await pool.query('SELECT 1');
    const dbLatencyMs = Date.now() - start;
    res.json(
      ok({
        status: 'READY',
        dependencies: {
          postgres: { status: 'UP', latencyMs: dbLatencyMs },
          outboxRelay: { status: 'UP' },
          cache: { status: 'UP' },
        },
      }),
    );
  } catch {
    res
      .status(503)
      .json(apiError('DEPENDENCY_UNAVAILABLE', 'PostgreSQL readiness check failed', [], undefined, req.requestId));
  }
});

app.get('/actuator/health', (_req, res) => {
  res.json({ status: 'UP', service: 'nexus-scm-api', timestamp: new Date().toISOString() });
});

app.get('/metrics', (_req, res) => {
  res.setHeader('Content-Type', 'text/plain; version=0.0.4; charset=utf-8');
  res.send(metrics.renderPrometheus());
});

app.get(['/openapi.json', '/v3/api-docs'], (_req, res) => {
  res.json(buildOpenApiSpec());
});

app.get(['/swagger-ui', '/swagger-ui/', '/'], (_req, res) => {
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.send(buildSwaggerUiHtml());
});

// ---------- API v1 ROUTES (ALL 18 MODULES) ----------

const apiV1 = express.Router();

apiV1.use('/', authRouter);
apiV1.use('/platform', platformRouter);
apiV1.use('/', tenantAdminRouter);
apiV1.use('/', analyticsRouter);
apiV1.use('/orders', ordersRouter);
apiV1.use('/inventory', inventoryRouter);
apiV1.use('/warehouses', warehousesRouter);
apiV1.use('/wms', wmsRouter);
apiV1.use('/logistics', logisticsRouter);
apiV1.use('/procurement', procurementRouter);
apiV1.use('/suppliers', suppliersRouter);
apiV1.use('/catalog/products', catalogRouter);
apiV1.use('/products', catalogRouter);
apiV1.use('/customers', customersRouter);
apiV1.use('/store-ops', storeOpsRouter);
apiV1.use('/returns', returnsRouter);
apiV1.use('/billing', billingRouter);
apiV1.use('/workflows', workflowsRouter);
apiV1.use('/copilot', copilotRouter);
apiV1.use('/integrations', integrationsRouter);
apiV1.use('/events', eventsStreamRouter);

app.use('/api/v1', apiV1);

// 404 fallback
app.use((req, res) => {
  res
    .status(404)
    .json(
      apiError(
        'RESOURCE_NOT_FOUND',
        `Endpoint ${req.method} ${req.originalUrl} not found`,
        [],
        undefined,
        req.requestId,
      ),
    );
});

// Centralized Global Exception Handler
app.use(errorHandler);

const PORT = Number.parseInt(process.env['PORT'] || '3000', 10) || 3000;
const HOST = '0.0.0.0';

if (process.env['NODE_ENV'] !== 'test') {
  app.listen(PORT, HOST, () => {
    logJson('INFO', 'server_started', {
      host: HOST,
      port: PORT,
      basePath: '/api/v1',
      swaggerUi: '/swagger-ui',
      openApi: '/openapi.json',
      metrics: '/metrics',
    });
  });
}
