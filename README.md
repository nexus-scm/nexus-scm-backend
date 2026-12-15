# Nexus SCM Cloud — Enterprise Backend API

Production-grade, multi-tenant, event-driven Supply Chain Control Tower backend built with **Node.js 22, Express, TypeScript, Drizzle ORM, and PostgreSQL 16 (Cloud SQL)**.

## Key Capabilities
- **18 Supply Chain & Governance Modules** under `/api/v1`: OMS/DOM, Unified IMS (FEFO Lots, Virtual Bundles, Blind Cycle Counts), WMS (Yard, GRN Putaway, Waves, Bins), RF Pack-Ship Station, TMS/Logistics/NDR/RTO, Procurement (3-Way Match), Suppliers, PIM Catalog, Customers & Store Ops (BOPIS/SFS/BORIS), RMA Returns, Marketplace Settlements & 3PL Billing, AI Demand Forecast & Dashboard Builder, Operational Copilot, Visual Workflow DAG Engine, Integration Hub (Outbox Replay, HMAC Webhooks, API Keys, Live SSE), Client Tenant Admin, and Platform Super Admin Control Plane.
- **Security & Multi-Tenancy**: Strict `tenant_id` isolation, 6 System Roles, 11 live DB-persisted RBAC permission keys, 11 per-tenant Module Entitlements, Warehouse-Scope enforcement, JWT + SHA-256 Refresh Token rotation with reuse family revocation, X-API-Key authentication, instant suspended-tenant lockout, SSRF webhook protection, CSV formula sanitization, and immutable audit logging.
- **Event-Driven Choreography**: Transactional Outbox (`domain_events`) + idempotent consumer deduplication (`processed_events`) + DLQ & manual replay + real-time tenant-scoped Server-Sent Events (`GET /api/v1/events/stream`).
- **Observability & Docs**: Structured JSON logging with secret redaction, `X-Request-Id` tracing, `GET /health/live`, `GET /health/ready`, Prometheus `GET /metrics`, OpenAPI 3.1 at `/openapi.json`, and Swagger UI at `/swagger-ui`.

## Quick Start

```bash
# 1. Start PostgreSQL 16 + Kafka KRaft + Redis 7 locally
docker compose up -d postgres redis kafka

# 2. Seed idempotent demo data
npm run seed

# 3. Run development server (port 3000)
npm run dev

# 4. Run automated integration tests
npx tsx --test tests/nexus.test.ts
```

See [FRONTEND_INTEGRATION.md](./FRONTEND_INTEGRATION.md) for React frontend wiring and demo credentials.
