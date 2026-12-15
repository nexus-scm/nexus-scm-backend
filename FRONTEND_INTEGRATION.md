# Nexus SCM Cloud — Frontend Integration Guide

This guide connects your existing Nexus SCM Cloud React + TypeScript frontend directly to this backend with **zero breaking UI changes**.

---

## 1. Environment Configuration

In your React frontend repository (`.env` or `.env.local`), point `VITE_API_BASE_URL` to this backend's `/api/v1` base path:

```env
VITE_API_BASE_URL=http://localhost:3000/api/v1
```

CORS is preconfigured to allow `Authorization`, `Content-Type`, `X-Tenant-Id`, `X-Request-Id`, `Idempotency-Key`, and `X-API-Key`, and exposes `X-Request-Id`, `Content-Disposition`, and `X-Idempotent-Replay`.

---

## 2. Wiring `/src/api/client.ts`

1. **Base URL & Envelope**: All REST responses match `ApiResponse<T>`:
   ```ts
   { success: true, data: T, message?: string, error: null, timestamp: string }
   ```
   All errors match `ApiError`:
   ```ts
   {
     success: false,
     data: null,
     message: string,
     error: { code: string, message: string, details: string[], fieldErrors?: Record<string, string>, traceId: string },
     timestamp: string
   }
   ```
2. **Axios 401 Refresh Queue**:
   - `POST /api/v1/auth/login` returns `{ accessToken, refreshToken, user, tenant }`.
   - On HTTP `401` with `error.code === 'TOKEN_EXPIRED'`, call `POST /api/v1/auth/refresh` with `{ refreshToken }` to receive rotated `{ accessToken, refreshToken, user }`.
   - If the server returns `401 REFRESH_TOKEN_REUSE_DETECTED` or `403 TENANT_SUSPENDED`, clear local storage and redirect to `/login`.
3. **Idempotency-Key**: Attach `Idempotency-Key: crypto.randomUUID()` on `POST /orders`, `POST /inventory/transfer`, `POST /wms/rf/sessions/:id/seal-ship`, and `POST /logistics/shipments`.

---

## 3. Wiring `/src/app/AppContext.tsx` & Live SSE Stream

1. On boot (when `accessToken` exists), call `GET /api/v1/auth/me` to hydrate:
   - `user` (`id, tenantId, email, fullName, role, roles, superAdmin, warehouseScope, permissions`)
   - `tenant` (`portalName, accentColor, enabledModules, plan, status, ...`)
   - `workspaces[]`
2. Connect the Live Ops Inspector & real-time KPIs to the authenticated tenant-scoped SSE endpoint:
   ```ts
   const es = new EventSource(
     `${import.meta.env.VITE_API_BASE_URL}/events/stream?token=${encodeURIComponent(accessToken)}`
   );
   es.onmessage = (e) => {
     const domainEvent = JSON.parse(e.data);
     // Append directly to Live Ops Inspector stream
   };
   ```

---

## 4. Complete 18-Module Endpoint Mapping (`/src/api/services.ts`)

| # | UI Module | Module Guard | Primary Backend Endpoints |
|---|-----------|--------------|---------------------------|
| 1 | Identity, Profile & Cmd+K | — | `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /auth/me`, `PATCH /users/me/profile`, `POST /users/me/change-password`, `GET /workspaces`, `GET /notifications`, `POST /notifications/:id/approve`, `GET /search?q=` |
| 2 | Executive Dashboard | — | `GET /dashboard/summary`, `POST /dashboard/rebalance-exceptions`, `GET /dashboard/export` |
| 3 | OMS & DOM | `OMS` | `GET/POST /orders`, `POST /orders/import-csv`, `GET /orders/export-csv`, `POST /orders/:id/allocate`, `POST /orders/bulk-allocate`, `POST /orders/:id/split`, `POST /orders/:id/reroute`, `POST /orders/:id/ship`, `POST /orders/:id/cancel`, `GET /orders/:id/documents/invoice` |
| 4 | Unified IMS & Cycle Counts | `IMS` | `GET /inventory`, `POST /inventory/import-csv`, `POST /inventory/:id/adjust`, `POST /inventory/transfer`, `PATCH /inventory/:id/channel-buffers`, `GET /inventory/lots`, `POST /inventory/lots/:id/quarantine`, `POST /inventory/lots/:id/release`, `GET/POST /inventory/bundles`, `GET/POST /inventory/cycle-counts`, `POST /inventory/cycle-counts/:id/{submit,approve,recount}`, `GET /inventory/movements`, `POST /inventory/:id/draft-reorder-po` |
| 5 | WMS Control Tower | `WMS` | `GET/POST/PATCH /warehouses`, `GET/POST /wms/yard-appointments`, `PATCH /wms/yard-appointments/:id/advance`, `GET/POST /wms/grns`, `POST /wms/grns/:id/putaway`, `GET/POST /wms/waves`, `PATCH /wms/waves/:id/advance`, `GET /wms/waves/:id/pick-list`, `GET/POST/PATCH /wms/bins` |
| 6 | RF Pack-Ship Station | `WMS` | `GET /wms/rf/queue`, `POST /wms/rf/sessions`, `POST /wms/rf/sessions/:sessionId/scan`, `POST /wms/rf/quote-rates`, `POST /wms/rf/sessions/:sessionId/seal-ship` |
| 7 | TMS, Manifests & NDR | `TMS` | `GET/POST /logistics/shipments`, `POST /logistics/rate-shop`, `POST /logistics/manifests/:code/close`, `GET /logistics/shipments/:id/label`, `POST /logistics/shipments/:id/ndr-resolve` |
| 8 | Procurement | `PROCUREMENT` | `GET/POST /procurement/purchase-orders`, `POST /procurement/purchase-orders/:id/{approve,send-asn,three-way-match}`, `GET /procurement/purchase-orders/export-csv` |
| 9 | Suppliers | `PROCUREMENT` | `GET/POST /suppliers`, `PATCH /suppliers/:id` |
| 10 | PIM Catalog | `PIM` | `GET/POST /catalog/products`, `GET/PUT /catalog/products/:id`, `POST /catalog/products/:id/syndicate`, `GET /catalog/products/export-csv` |
| 11 | Customers & Store Ops | `OMS` | `GET/POST/PATCH /customers`, `GET/POST /store-ops/tasks`, `PATCH /store-ops/tasks/:id/advance` |
| 12 | RMA Returns | `RETURNS` | `GET/POST /returns`, `POST /returns/:id/qc` |
| 13 | Settlements & 3PL | `BILLING_3PL` | `GET /billing/settlements`, `POST /billing/settlements/:id/{reconcile,dispute}`, `GET /billing/3pl`, `POST /billing/3pl/:id/advance` |
| 14 | AI Forecast & Builder | `ANALYTICS` | `GET /analytics/forecast`, `POST /analytics/forecast/auto-draft-pos`, `GET/PUT /analytics/dashboard-layout` |
| 15 | Nexus AI Copilot | `AI_COPILOT` | `POST /copilot/query`, `POST /copilot/execute` |
| 16 | Visual Workflow DAG | `WORKFLOWS` | `GET/PUT /workflows/graph`, `POST /workflows/graph/simulate`, `GET /workflows/rules`, `PATCH /workflows/rules/:id/toggle` |
| 17 | Integration Hub & Kafka | — | `GET /integrations/events`, `POST /integrations/events/:id/replay`, `GET/POST /integrations/webhooks`, `POST /integrations/webhooks/:id/retry`, `GET/POST /integrations/credentials`, `POST /integrations/credentials/:id/revoke`, `GET /events/stream` |
| 18 | Tenant & Platform Admin | — | `/admin/{users,rbac,branding,entitlements,audit-logs}`, `/platform/{overview,tenants,impersonation/exit,audit-logs}` |

---

## 5. Seeded Demo Accounts (Password: `password123`)

| Role | Email | Tenant | Warehouse Scope |
|------|-------|--------|-----------------|
| Platform Super Admin | `superadmin@nexus-scm.io` | Global Retail Corp | All Warehouses |
| Client Tenant Admin | `admin@globalretail.io` | Global Retail Corp (`ACTIVE`) | All Warehouses |
| VP Supply Chain | `vp.supplychain@globalretail.io` | Global Retail Corp (`ACTIVE`) | All Warehouses |
| Warehouse Manager | `m.alvarez@globalretail.io` | Global Retail Corp (`ACTIVE`) | `wh-newark-02` (Newark FC-02) |
| Client Tenant Admin | `admin@freshcart.co` | FreshCart D2C (`ACTIVE`, Growth plan) | All Warehouses |
