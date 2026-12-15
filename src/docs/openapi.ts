import { ALL_MODULES, ALL_PERMISSIONS, KafkaTopics } from '../types/api.js';

export function buildOpenApiSpec() {
  return {
    openapi: '3.1.0',
    info: {
      title: 'Nexus SCM Cloud Enterprise API',
      version: '2.0.0',
      description:
        'Multi-tenant, event-driven Omnichannel Supply Chain Control Tower REST API covering all 18 operational & governance modules, Transactional Outbox + Kafka DLQ choreography, RBAC matrix enforcement, Warehouse-Scope isolation, and live SSE streaming.',
    },
    servers: [{ url: '/api/v1', description: 'Nexus SCM API v1' }],
    components: {
      securitySchemes: {
        BearerAuth: { type: 'http', scheme: 'bearer', bearerFormat: 'JWT' },
        ApiKeyAuth: { type: 'apiKey', in: 'header', name: 'X-API-Key' },
        TenantHeader: { type: 'apiKey', in: 'header', name: 'X-Tenant-Id' },
      },
      schemas: {
        ApiResponse: {
          type: 'object',
          properties: {
            success: { type: 'boolean', example: true },
            data: { type: 'object' },
            message: { type: 'string', nullable: true },
            error: { type: 'object', nullable: true },
            timestamp: { type: 'string', format: 'date-time' },
          },
        },
        ApiError: {
          type: 'object',
          properties: {
            success: { type: 'boolean', example: false },
            data: { nullable: true, example: null },
            message: { type: 'string', example: 'Available stock (4) is less than requested quantity (10)' },
            error: {
              type: 'object',
              properties: {
                code: { type: 'string', example: 'INSUFFICIENT_INVENTORY' },
                message: { type: 'string' },
                details: { type: 'array', items: { type: 'string' } },
                fieldErrors: { type: 'object', additionalProperties: { type: 'string' } },
                traceId: { type: 'string', example: 'req_01j8z4c9a1...' },
              },
            },
            timestamp: { type: 'string', format: 'date-time' },
          },
        },
        PageResponse: {
          type: 'object',
          properties: {
            content: { type: 'array', items: { type: 'object' } },
            page: { type: 'integer', example: 0 },
            size: { type: 'integer', example: 25 },
            totalElements: { type: 'integer', example: 142 },
            totalPages: { type: 'integer', example: 6 },
            last: { type: 'boolean', example: false },
          },
        },
      },
    },
    security: [{ BearerAuth: [] }, { ApiKeyAuth: [] }],
    tags: [
      { name: '1. Identity & Search', description: 'Auth, JWT Refresh Rotation, Profile, Workspaces, Notifications, Global Search' },
      { name: '2. Executive Dashboard', description: 'Control Tower KPIs, Auto-Rebalance Exceptions, CSV Export' },
      { name: '3. OMS & DOM', description: 'Module: OMS — Sales Orders, Allocation, Split, Reroute, Ship, Cancel, GST Invoice' },
      { name: '4. IMS Inventory', description: 'Module: IMS — Unified Ledger, STO Transfers, FEFO Lots, Bundles, Blind Cycle Counts' },
      { name: '5. WMS Warehouse', description: 'Module: WMS — Nodes, Yard Appointments, Inbound GRN Putaway, Waves, Bins' },
      { name: '6. RF Pack-Ship Station', description: 'Module: WMS (WMS.RF.EXECUTE) — Session Lock, Barcode Scan, Cartonization, Seal & Ship' },
      { name: '7. TMS Logistics', description: 'Module: TMS — Rate Shop, Shipments, Manifest Close, 4x6 Labels, NDR/RTO' },
      { name: '8. Procurement', description: 'Module: PROCUREMENT — Purchase Orders, Approval, ASN, 3-Way Match' },
      { name: '9. Suppliers', description: 'Module: PROCUREMENT — Vendor Scorecards & Onboarding' },
      { name: '10. PIM Catalog', description: 'Module: PIM — Product Master, Completeness, Channel Syndication' },
      { name: '11. Customers & Store Ops', description: 'Module: OMS — B2B Credit Limits, BOPIS / Ship-from-Store / BORIS' },
      { name: '12. RMA Returns', description: 'Module: RETURNS — Return Authorization & QC Restock / Quarantine' },
      { name: '13. Billing & 3PL', description: 'Module: BILLING_3PL — Marketplace Settlements & 3PL Invoicing' },
      { name: '14. Analytics & Forecast', description: 'Module: ANALYTICS — AI Demand Curve, Auto-Draft POs, Dashboard Builder' },
      { name: '15. AI Copilot', description: 'Module: AI_COPILOT — Telemetry Query & Permissioned Action Execution' },
      { name: '16. Workflow DAG Engine', description: 'Module: WORKFLOWS — Acyclic DAG Editor, Dry-Run Simulation, Rules' },
      { name: '17. Integration Hub & SSE', description: 'Kafka Outbox Replay, SSRF-Protected Webhooks, SHA-256 API Keys, SSE Stream' },
      { name: '18. Tenant & Platform Admin', description: 'Client Tenant Admin Console & Platform Super Admin Control Plane' },
    ],
    'x-nexus-rbac-permissions': ALL_PERMISSIONS,
    'x-nexus-tenant-modules': ALL_MODULES,
    'x-nexus-kafka-topics': Object.values(KafkaTopics),
    paths: {
      '/auth/login': { post: { tags: ['1. Identity & Search'], summary: 'Authenticate user and issue JWT + Refresh Token' } },
      '/auth/refresh': { post: { tags: ['1. Identity & Search'], summary: 'Rotate refresh token with reuse-detection family revocation' } },
      '/auth/logout': { post: { tags: ['1. Identity & Search'], summary: 'Revoke access & refresh tokens' } },
      '/auth/me': { get: { tags: ['1. Identity & Search'], summary: 'Active user profile, permissions, tenant branding & workspaces' } },
      '/auth/forgot-password': { post: { tags: ['1. Identity & Search'], summary: 'Request password reset (enumeration-safe 200)' } },
      '/auth/reset-password': { post: { tags: ['1. Identity & Search'], summary: 'Complete password reset with single-use token' } },
      '/users/me/profile': { patch: { tags: ['1. Identity & Search'], summary: 'Update profile fullName / warehouseScope' } },
      '/users/me/change-password': { post: { tags: ['1. Identity & Search'], summary: 'Change password and increment tokenVersion' } },
      '/workspaces': { get: { tags: ['1. Identity & Search'], summary: 'List accessible tenant workspaces' } },
      '/notifications': { get: { tags: ['1. Identity & Search'], summary: 'List approval & operational notifications' } },
      '/notifications/{id}/approve': { post: { tags: ['1. Identity & Search'], summary: 'Approve linked PO or workflow notification atomically' } },
      '/search': { get: { tags: ['1. Identity & Search'], summary: 'Global Cmd+K search across 7 modules (tenant + warehouseScope)' } },

      '/dashboard/summary': { get: { tags: ['2. Executive Dashboard'], summary: 'Executive KPIs, revenue vs forecast, regional DC metrics, top exceptions' } },
      '/dashboard/rebalance-exceptions': { post: { tags: ['2. Executive Dashboard'], summary: 'DOM auto-rebalance EXCEPTION orders [OMS.ORDER.SPLIT]' } },
      '/dashboard/export': { get: { tags: ['2. Executive Dashboard'], summary: 'Formula-sanitized CSV export of dashboard orders' } },

      '/orders': {
        get: { tags: ['3. OMS & DOM'], summary: 'Paginated sales orders [OMS | OMS.ORDER.READ]' },
        post: { tags: ['3. OMS & DOM'], summary: 'Create order with quota, B2B credit limit & Idempotency-Key [OMS | OMS.ORDER.CREATE]' },
      },
      '/orders/import-csv': { post: { tags: ['3. OMS & DOM'], summary: 'Bulk CSV order import (max 5,000 rows) [OMS | OMS.ORDER.CREATE]' } },
      '/orders/export-csv': { get: { tags: ['3. OMS & DOM'], summary: 'CSV export of sales orders [OMS | OMS.ORDER.READ]' } },
      '/orders/{id}': { get: { tags: ['3. OMS & DOM'], summary: 'Get order with lines and timeline [OMS | OMS.ORDER.READ]' } },
      '/orders/{id}/allocate': { post: { tags: ['3. OMS & DOM'], summary: 'SELECT FOR UPDATE inventory allocation [OMS | OMS.ORDER.CREATE]' } },
      '/orders/bulk-allocate': { post: { tags: ['3. OMS & DOM'], summary: 'Bulk allocate multiple orders [OMS | OMS.ORDER.CREATE]' } },
      '/orders/{id}/split': { post: { tags: ['3. OMS & DOM'], summary: 'DOM split order into child -S2 order [OMS | OMS.ORDER.SPLIT]' } },
      '/orders/{id}/reroute': { post: { tags: ['3. OMS & DOM'], summary: 'Release & reroute order to target DC [OMS | OMS.ORDER.SPLIT]' } },
      '/orders/{id}/ship': { post: { tags: ['3. OMS & DOM'], summary: 'Dispatch order and generate AWB [OMS | TMS.DISPATCH]' } },
      '/orders/{id}/cancel': { post: { tags: ['3. OMS & DOM'], summary: 'Cancel unshipped order and release stock [OMS | OMS.ORDER.CREATE]' } },
      '/orders/{id}/documents/invoice': { get: { tags: ['3. OMS & DOM'], summary: '18% GST Tax Invoice & Packing Slip payload' } },

      '/inventory': { get: { tags: ['4. IMS Inventory'], summary: 'Unified inventory balances [IMS]' } },
      '/inventory/import-csv': { post: { tags: ['4. IMS Inventory'], summary: 'Bulk inventory CSV import [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/{id}/adjust': { post: { tags: ['4. IMS Inventory'], summary: 'Adjust stock with negative-ATP protection [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/transfer': { post: { tags: ['4. IMS Inventory'], summary: 'Atomic Inter-DC STO transfer + DOM auto-rebalance [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/{id}/channel-buffers': { patch: { tags: ['4. IMS Inventory'], summary: 'Update Shopify/Amazon/EDI ATP safety buffers [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/lots': { get: { tags: ['4. IMS Inventory'], summary: 'FEFO-ordered lot/batch ledger [IMS]' } },
      '/inventory/lots/{id}/quarantine': { post: { tags: ['4. IMS Inventory'], summary: 'Quarantine lot and deduct from sellable ATP [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/lots/{id}/release': { post: { tags: ['4. IMS Inventory'], summary: 'Release non-expired lot back to ACTIVE [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/bundles': {
        get: { tags: ['4. IMS Inventory'], summary: 'Product bundles with computed virtualAtp [IMS]' },
        post: { tags: ['4. IMS Inventory'], summary: 'Create product kit/bundle [IMS | IMS.INVENTORY.ADJUST]' },
      },
      '/inventory/cycle-counts': {
        get: { tags: ['4. IMS Inventory'], summary: 'Cycle count tasks (blind systemQty masking for non-approvers) [IMS]' },
        post: { tags: ['4. IMS Inventory'], summary: 'Create blind cycle count task [IMS]' },
      },
      '/inventory/cycle-counts/{id}/submit': { post: { tags: ['4. IMS Inventory'], summary: 'Submit physical count [IMS | WMS.RF.EXECUTE]' } },
      '/inventory/cycle-counts/{id}/approve': { post: { tags: ['4. IMS Inventory'], summary: 'Approve variance & post adjustment [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/cycle-counts/{id}/recount': { post: { tags: ['4. IMS Inventory'], summary: 'Reset count for blind recount [IMS | IMS.INVENTORY.ADJUST]' } },
      '/inventory/movements': { get: { tags: ['4. IMS Inventory'], summary: 'Immutable stock movement ledger [IMS]' } },
      '/inventory/{id}/draft-reorder-po': { post: { tags: ['4. IMS Inventory'], summary: 'Draft replenishment PO from low-stock item [IMS]' } },

      '/warehouses': {
        get: { tags: ['5. WMS Warehouse'], summary: 'List warehouse nodes [WMS]' },
        post: { tags: ['5. WMS Warehouse'], summary: 'Create warehouse node [WMS]' },
      },
      '/warehouses/{id}': { patch: { tags: ['5. WMS Warehouse'], summary: 'Update warehouse metrics/status [WMS]' } },
      '/wms/yard-appointments': {
        get: { tags: ['5. WMS Warehouse'], summary: 'List yard appointments [WMS]' },
        post: { tags: ['5. WMS Warehouse'], summary: 'Schedule yard appointment [WMS]' },
      },
      '/wms/yard-appointments/{id}/advance': { patch: { tags: ['5. WMS Warehouse'], summary: 'Advance SCHEDULED -> CHECKED_IN -> AT_DOCK -> DEPARTED [WMS]' } },
      '/wms/grns': {
        get: { tags: ['5. WMS Warehouse'], summary: 'List inbound GRNs [WMS]' },
        post: { tags: ['5. WMS Warehouse'], summary: 'Create GRN from APPROVED PO [WMS]' },
      },
      '/wms/grns/{id}/putaway': { post: { tags: ['5. WMS Warehouse'], summary: 'Complete putaway, credit IMS & optional lot creation [WMS]' } },
      '/wms/waves': {
        get: { tags: ['5. WMS Warehouse'], summary: 'List picking waves [WMS]' },
        post: { tags: ['5. WMS Warehouse'], summary: 'Release picking wave [WMS | WMS.WAVE.RELEASE]' },
      },
      '/wms/waves/{id}/advance': { patch: { tags: ['5. WMS Warehouse'], summary: 'Advance NEW -> PICKING -> COMPLETED [WMS | WMS.WAVE.RELEASE]' } },
      '/wms/waves/{id}/pick-list': { get: { tags: ['5. WMS Warehouse'], summary: 'Printable pick-list document payload [WMS]' } },
      '/wms/bins': {
        get: { tags: ['5. WMS Warehouse'], summary: 'List warehouse bin locations [WMS]' },
        post: { tags: ['5. WMS Warehouse'], summary: 'Create bin location [WMS]' },
      },
      '/wms/bins/{id}': { patch: { tags: ['5. WMS Warehouse'], summary: 'Update bin capacity or SKU assignment [WMS]' } },

      '/wms/rf/queue': { get: { tags: ['6. RF Pack-Ship Station'], summary: 'Operator RF queue (PACK_SHIP / PICK_RF / RECEIVE_GRN) [WMS | WMS.RF.EXECUTE]' } },
      '/wms/rf/sessions': { post: { tags: ['6. RF Pack-Ship Station'], summary: 'Start/lock RF session for 15 minutes [WMS | WMS.RF.EXECUTE]' } },
      '/wms/rf/sessions/{sessionId}/scan': { post: { tags: ['6. RF Pack-Ship Station'], summary: 'Scan barcode/serial with overscan & cartonization checks [WMS | WMS.RF.EXECUTE]' } },
      '/wms/rf/quote-rates': { post: { tags: ['6. RF Pack-Ship Station'], summary: 'Quote carrier rate cards by weight [WMS | WMS.RF.EXECUTE]' } },
      '/wms/rf/sessions/{sessionId}/seal-ship': { post: { tags: ['6. RF Pack-Ship Station'], summary: 'Seal carton, deduct stock, create Shipment & 4x6 AWB label (Idempotency-Key) [WMS | WMS.RF.EXECUTE]' } },

      '/logistics/shipments': {
        get: { tags: ['7. TMS Logistics'], summary: 'List shipments [TMS]' },
        post: { tags: ['7. TMS Logistics'], summary: 'Dispatch shipment (Idempotency-Key) [TMS | TMS.DISPATCH]' },
      },
      '/logistics/rate-shop': { post: { tags: ['7. TMS Logistics'], summary: 'Carrier rate shopping [TMS]' } },
      '/logistics/manifests/{manifestCode}/close': { post: { tags: ['7. TMS Logistics'], summary: 'Close manifest & generate handover document [TMS | TMS.DISPATCH]' } },
      '/logistics/shipments/{id}/label': { get: { tags: ['7. TMS Logistics'], summary: '4x6 thermal AWB label payload [TMS]' } },
      '/logistics/shipments/{id}/ndr-resolve': { post: { tags: ['7. TMS Logistics'], summary: 'Resolve NDR: REATTEMPT / DELIVERED / CONVERT_RTO (idempotent RMA) [TMS | TMS.DISPATCH]' } },

      '/procurement/purchase-orders': {
        get: { tags: ['8. Procurement'], summary: 'List purchase orders [PROCUREMENT]' },
        post: { tags: ['8. Procurement'], summary: 'Create DRAFT PO + approval notification [PROCUREMENT]' },
      },
      '/procurement/purchase-orders/{id}/approve': { post: { tags: ['8. Procurement'], summary: 'Approve DRAFT PO [PROCUREMENT]' } },
      '/procurement/purchase-orders/{id}/send-asn': { post: { tags: ['8. Procurement'], summary: 'Send ASN -> IN_TRANSIT + create WMS GRN [PROCUREMENT]' } },
      '/procurement/purchase-orders/{id}/three-way-match': { post: { tags: ['8. Procurement'], summary: '3-way match PO vs GRN vs Invoice (+/-1% tolerance) [PROCUREMENT]' } },
      '/procurement/purchase-orders/export-csv': { get: { tags: ['8. Procurement'], summary: 'Export POs to CSV [PROCUREMENT]' } },

      '/suppliers': {
        get: { tags: ['9. Suppliers'], summary: 'List suppliers & scorecards [PROCUREMENT]' },
        post: { tags: ['9. Suppliers'], summary: 'Create supplier (unique code) [PROCUREMENT]' },
      },
      '/suppliers/{id}': { patch: { tags: ['9. Suppliers'], summary: 'Update supplier scorecard [PROCUREMENT]' } },

      '/catalog/products': {
        get: { tags: ['10. PIM Catalog'], summary: 'List catalog products [PIM]' },
        post: { tags: ['10. PIM Catalog'], summary: 'Create product with computed completenessPct [PIM]' },
      },
      '/catalog/products/{id}': {
        get: { tags: ['10. PIM Catalog'], summary: 'Get product detail [PIM]' },
        put: { tags: ['10. PIM Catalog'], summary: 'Update product & recompute completeness [PIM]' },
      },
      '/catalog/products/{id}/syndicate': { post: { tags: ['10. PIM Catalog'], summary: 'Syndicate product to channels via Kafka [PIM]' } },
      '/catalog/products/export-csv': { get: { tags: ['10. PIM Catalog'], summary: 'Export PIM catalog CSV [PIM]' } },

      '/customers': {
        get: { tags: ['11. Customers & Store Ops'], summary: 'List customers & B2B credit usage [OMS]' },
        post: { tags: ['11. Customers & Store Ops'], summary: 'Create customer [OMS]' },
      },
      '/customers/{id}': { patch: { tags: ['11. Customers & Store Ops'], summary: 'Update customer tier/credit limit [OMS]' } },
      '/store-ops/tasks': {
        get: { tags: ['11. Customers & Store Ops'], summary: 'List BOPIS / SFS / BORIS tasks [OMS]' },
        post: { tags: ['11. Customers & Store Ops'], summary: 'Create store ops task [OMS]' },
      },
      '/store-ops/tasks/{id}/advance': { patch: { tags: ['11. Customers & Store Ops'], summary: 'Advance PENDING -> PICKING -> READY -> COMPLETED [OMS]' } },

      '/returns': {
        get: { tags: ['12. RMA Returns'], summary: 'List returns [RETURNS]' },
        post: { tags: ['12. RMA Returns'], summary: 'Create RMA with returnable qty guard [RETURNS]' },
      },
      '/returns/{id}/qc': { post: { tags: ['12. RMA Returns'], summary: 'QC PASSED (restock ATP) or FAILED (quarantine) [RETURNS]' } },

      '/billing/settlements': { get: { tags: ['13. Billing & 3PL'], summary: 'List marketplace settlements [BILLING_3PL]' } },
      '/billing/settlements/{id}/reconcile': { post: { tags: ['13. Billing & 3PL'], summary: 'Reconcile settlement [BILLING_3PL | BILLING.SETTLEMENT.APPROVE]' } },
      '/billing/settlements/{id}/dispute': { post: { tags: ['13. Billing & 3PL'], summary: 'Dispute settlement variance [BILLING_3PL | BILLING.SETTLEMENT.APPROVE]' } },
      '/billing/3pl': { get: { tags: ['13. Billing & 3PL'], summary: 'List 3PL client billing statements [BILLING_3PL]' } },
      '/billing/3pl/{id}/advance': { post: { tags: ['13. Billing & 3PL'], summary: 'Advance PENDING -> INVOICED -> RECONCILED [BILLING_3PL | BILLING.SETTLEMENT.APPROVE]' } },

      '/analytics/forecast': { get: { tags: ['14. Analytics & Forecast'], summary: 'AI demand forecast curve & SKU stockout risk [ANALYTICS]' } },
      '/analytics/forecast/auto-draft-pos': { post: { tags: ['14. Analytics & Forecast'], summary: 'Auto-draft replenishment POs for forecasted low-stock SKUs [ANALYTICS]' } },
      '/analytics/dashboard-layout': {
        get: { tags: ['14. Analytics & Forecast'], summary: 'Get custom widget layout [ANALYTICS]' },
        put: { tags: ['14. Analytics & Forecast'], summary: 'Persist custom widget layout [ANALYTICS]' },
      },

      '/copilot/query': { post: { tags: ['15. AI Copilot'], summary: 'Query live operational telemetry & recommended actions [AI_COPILOT]' } },
      '/copilot/execute': { post: { tags: ['15. AI Copilot'], summary: 'Execute permission-checked Copilot action [AI_COPILOT]' } },

      '/workflows/graph': {
        get: { tags: ['16. Workflow DAG Engine'], summary: 'Get visual workflow DAG [WORKFLOWS]' },
        put: { tags: ['16. Workflow DAG Engine'], summary: 'Validate acyclic DAG & publish bumped version [WORKFLOWS | WORKFLOW.MANAGE]' },
      },
      '/workflows/graph/simulate': { post: { tags: ['16. Workflow DAG Engine'], summary: 'Dry-run topological execution trace [WORKFLOWS]' } },
      '/workflows/rules': { get: { tags: ['16. Workflow DAG Engine'], summary: 'List workflow automation rules [WORKFLOWS]' } },
      '/workflows/rules/{id}/toggle': { patch: { tags: ['16. Workflow DAG Engine'], summary: 'Publish/pause workflow rule [WORKFLOWS | WORKFLOW.MANAGE]' } },

      '/integrations/events': { get: { tags: ['17. Integration Hub & SSE'], summary: 'List transactional outbox / Kafka domain events' } },
      '/integrations/events/{id}/replay': { post: { tags: ['17. Integration Hub & SSE'], summary: 'Replay domain event from outbox/DLQ [TENANT.SETTINGS.MANAGE]' } },
      '/integrations/webhooks': {
        get: { tags: ['17. Integration Hub & SSE'], summary: 'List outbound webhooks' },
        post: { tags: ['17. Integration Hub & SSE'], summary: 'Register HMAC-SHA256 webhook with SSRF blocklist [TENANT.SETTINGS.MANAGE]' },
      },
      '/integrations/webhooks/{id}/retry': { post: { tags: ['17. Integration Hub & SSE'], summary: 'Retry webhook delivery [TENANT.SETTINGS.MANAGE]' } },
      '/integrations/credentials': {
        get: { tags: ['17. Integration Hub & SSE'], summary: 'List tenant API credentials (masked prefixes)' },
        post: { tags: ['17. Integration Hub & SSE'], summary: 'Generate SHA-256 hashed API key [TENANT.SETTINGS.MANAGE]' },
      },
      '/integrations/credentials/{id}/revoke': { post: { tags: ['17. Integration Hub & SSE'], summary: 'Revoke API credential [TENANT.SETTINGS.MANAGE]' } },
      '/events/stream': { get: { tags: ['17. Integration Hub & SSE'], summary: 'Authenticated tenant-scoped Server-Sent Events stream' } },

      '/admin/users': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'List tenant users [TENANT.USER.MANAGE]' } },
      '/admin/users/invite': { post: { tags: ['18. Tenant & Platform Admin'], summary: 'Invite user (seat quota + anti-escalation) [TENANT.USER.MANAGE]' } },
      '/admin/users/{id}': { patch: { tags: ['18. Tenant & Platform Admin'], summary: 'Update user role/scope/status (last-admin guard) [TENANT.USER.MANAGE]' } },
      '/admin/users/{id}/revoke-sessions': { post: { tags: ['18. Tenant & Platform Admin'], summary: 'Revoke all active sessions for user [TENANT.USER.MANAGE]' } },
      '/admin/rbac': {
        get: { tags: ['18. Tenant & Platform Admin'], summary: 'Get live tenant RBAC matrix [TENANT.USER.MANAGE]' },
        put: { tags: ['18. Tenant & Platform Admin'], summary: 'Update RBAC matrix with lockout guard [TENANT.USER.MANAGE]' },
      },
      '/admin/branding': {
        get: { tags: ['18. Tenant & Platform Admin'], summary: 'Get tenant branding & security settings [TENANT.SETTINGS.MANAGE]' },
        put: { tags: ['18. Tenant & Platform Admin'], summary: 'Update branding, customDomain, SSO & MFA [TENANT.SETTINGS.MANAGE]' },
      },
      '/admin/entitlements': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'Get plan quotas and enabledModules' } },
      '/admin/audit-logs': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'Paginated immutable tenant audit logs' } },
      '/admin/audit-logs/export-csv': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'Formula-safe CSV audit export' } },

      '/platform/overview': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'Cross-tenant fleet MRR, active counts & governance logs [Platform Super Admin]' } },
      '/platform/tenants': {
        get: { tags: ['18. Tenant & Platform Admin'], summary: 'List all tenants [Platform Super Admin]' },
        post: { tags: ['18. Tenant & Platform Admin'], summary: 'Provision tenant + RBAC + default DC + Client Tenant Admin [Platform Super Admin]' },
      },
      '/platform/tenants/{id}/status': { patch: { tags: ['18. Tenant & Platform Admin'], summary: 'Activate or suspend tenant (instant session lockout) [Platform Super Admin]' } },
      '/platform/tenants/{id}/branding': { patch: { tags: ['18. Tenant & Platform Admin'], summary: 'Update tenant branding [Platform Super Admin]' } },
      '/platform/tenants/{id}/modules': { patch: { tags: ['18. Tenant & Platform Admin'], summary: 'Update enabledModules entitlements [Platform Super Admin]' } },
      '/platform/tenants/{id}/subscription': { patch: { tags: ['18. Tenant & Platform Admin'], summary: 'Update plan, seatLimit, orderQuota, MRR [Platform Super Admin]' } },
      '/platform/tenants/{id}/impersonate': { post: { tags: ['18. Tenant & Platform Admin'], summary: 'Issue 30m audited impersonation JWT [Platform Super Admin]' } },
      '/platform/impersonation/exit': { post: { tags: ['18. Tenant & Platform Admin'], summary: 'End impersonation & write GOVERNANCE audit entry' } },
      '/platform/audit-logs': { get: { tags: ['18. Tenant & Platform Admin'], summary: 'Cross-tenant governance audit log [Platform Super Admin]' } },
    },
  };
}

export function buildSwaggerUiHtml(): string {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Nexus SCM Cloud — OpenAPI 3.1 Control Tower</title>
  <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5.17.14/swagger-ui.css" />
  <style>
    body { margin: 0; background: #0f172a; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
    .nexus-banner { background: linear-gradient(90deg, #0f172a, #1e3a8a); color: #f8fafc; padding: 14px 24px; display: flex; justify-content: space-between; align-items: center; border-bottom: 1px solid #334155; }
    .nexus-banner h1 { margin: 0; font-size: 18px; letter-spacing: 0.3px; }
    .nexus-banner .links a { color: #93c5fd; margin-left: 16px; text-decoration: none; font-size: 13px; }
    #swagger-ui { background: #ffffff; }
  </style>
</head>
<body>
  <div class="nexus-banner">
    <h1>Nexus SCM Cloud — Enterprise Backend API v2.0 (OpenAPI 3.1)</h1>
    <div class="links">
      <a href="/openapi.json" target="_blank">openapi.json</a>
      <a href="/health/ready" target="_blank">/health/ready</a>
      <a href="/metrics" target="_blank">/metrics</a>
    </div>
  </div>
  <div id="swagger-ui"></div>
  <script src="https://unpkg.com/swagger-ui-dist@5.17.14/swagger-ui-bundle.js"></script>
  <script>
    window.onload = () => {
      SwaggerUIBundle({
        url: '/openapi.json',
        dom_id: '#swagger-ui',
        deepLinking: true,
        persistAuthorization: true,
      });
    };
  </script>
</body>
</html>`;
}
