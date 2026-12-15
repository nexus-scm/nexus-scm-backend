-- ============================================================================
-- Nexus SCM Cloud — Versioned PostgreSQL 16 Migration (001_nexus_scm_schema.sql)
-- Multi-tenant schema (39 tables), composite tenant indexes, optimistic locking,
-- and CHECK constraints (on_hand >= 0, reserved >= 0, reserved <= on_hand).
-- ============================================================================

CREATE TABLE IF NOT EXISTS tenants (
  id TEXT PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL,
  portal_name TEXT NOT NULL,
  accent_color TEXT NOT NULL DEFAULT '#2563EB',
  plan TEXT NOT NULL DEFAULT 'Starter',
  region TEXT NOT NULL DEFAULT 'US-EAST',
  active_users INTEGER NOT NULL DEFAULT 1,
  seat_limit INTEGER NOT NULL DEFAULT 25,
  monthly_orders INTEGER NOT NULL DEFAULT 0,
  order_quota INTEGER NOT NULL DEFAULT 25000,
  mrr DOUBLE PRECISION NOT NULL DEFAULT 1500,
  custom_domain TEXT,
  sso_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  mfa_required BOOLEAN NOT NULL DEFAULT FALSE,
  enabled_modules JSONB NOT NULL DEFAULT '[]'::jsonb,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS tenant_users (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
  firebase_uid TEXT UNIQUE,
  full_name TEXT NOT NULL,
  email TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL,
  warehouse_scope TEXT,
  mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  last_active TIMESTAMPTZ,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  token_version INTEGER NOT NULL DEFAULT 1,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_tenant_users_tenant ON tenant_users (tenant_id, email);

CREATE TABLE IF NOT EXISTS refresh_tokens (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  user_id TEXT NOT NULL REFERENCES tenant_users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  family_id TEXT NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL,
  revoked BOOLEAN NOT NULL DEFAULT FALSE,
  replaced_by_hash TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_family ON refresh_tokens (tenant_id, family_id);

CREATE TABLE IF NOT EXISTS rbac_policies (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
  role TEXT NOT NULL,
  permissions JSONB NOT NULL DEFAULT '[]'::jsonb,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_rbac_tenant_role UNIQUE (tenant_id, role)
);

CREATE TABLE IF NOT EXISTS audit_logs (
  id TEXT PRIMARY KEY,
  timestamp TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  tenant_id TEXT NOT NULL,
  actor_email TEXT NOT NULL,
  actor_role TEXT NOT NULL,
  impersonated_by TEXT,
  action TEXT NOT NULL,
  target TEXT NOT NULL,
  severity TEXT NOT NULL DEFAULT 'INFO',
  before_state JSONB,
  after_state JSONB,
  ip_address TEXT,
  request_id TEXT,
  metadata JSONB DEFAULT '{}'::jsonb
);
CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_ts ON audit_logs (tenant_id, timestamp DESC);

CREATE TABLE IF NOT EXISTS warehouses (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  code TEXT NOT NULL,
  name TEXT NOT NULL,
  region TEXT NOT NULL,
  utilization_pct INTEGER NOT NULL DEFAULT 65,
  active_waves INTEGER NOT NULL DEFAULT 0,
  open_grns INTEGER NOT NULL DEFAULT 0,
  pick_rate_per_hr INTEGER NOT NULL DEFAULT 180,
  dock_doors_total INTEGER NOT NULL DEFAULT 16,
  dock_doors_active INTEGER NOT NULL DEFAULT 8,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_warehouses_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS inventory_balances (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  sku TEXT NOT NULL,
  name TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  batch TEXT,
  bin_location TEXT NOT NULL,
  abc_class TEXT NOT NULL DEFAULT 'A',
  on_hand INTEGER NOT NULL DEFAULT 0 CHECK (on_hand >= 0),
  reserved INTEGER NOT NULL DEFAULT 0 CHECK (reserved >= 0),
  available INTEGER NOT NULL DEFAULT 0 CHECK (available >= 0),
  reorder_point INTEGER NOT NULL DEFAULT 20,
  unit_cost DOUBLE PRECISION NOT NULL DEFAULT 0,
  expiry_date TEXT,
  last_cycle_count TEXT,
  channel_buffers JSONB NOT NULL DEFAULT '{"shopify":5,"amazon":5,"edi":5}'::jsonb,
  status TEXT NOT NULL DEFAULT 'IN_STOCK',
  version INTEGER NOT NULL DEFAULT 1,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT chk_inventory_reserved_le_on_hand CHECK (reserved <= on_hand),
  CONSTRAINT uq_inventory_tenant_sku_wh UNIQUE (tenant_id, sku, warehouse_id)
);

CREATE TABLE IF NOT EXISTS sales_orders (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  order_number TEXT NOT NULL,
  channel TEXT NOT NULL,
  customer TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  items_count INTEGER NOT NULL DEFAULT 0,
  total_amount DOUBLE PRECISION NOT NULL DEFAULT 0,
  sla_deadline TEXT NOT NULL,
  sla_due_at TIMESTAMPTZ NOT NULL,
  priority TEXT NOT NULL DEFAULT 'STANDARD',
  status TEXT NOT NULL DEFAULT 'NEW',
  exception_reason TEXT,
  parent_order_number TEXT,
  split_label TEXT,
  wave_number TEXT,
  awb TEXT,
  carrier TEXT,
  packed_weight_kg DOUBLE PRECISION,
  box_type TEXT,
  version INTEGER NOT NULL DEFAULT 1,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_orders_tenant_num UNIQUE (tenant_id, order_number)
);
CREATE INDEX IF NOT EXISTS idx_orders_tenant_status ON sales_orders (tenant_id, status);

CREATE TABLE IF NOT EXISTS returns (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  rma_number TEXT NOT NULL,
  order_number TEXT NOT NULL,
  sku TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  reason TEXT NOT NULL,
  qty INTEGER NOT NULL DEFAULT 1 CHECK (qty > 0),
  refund_amount DOUBLE PRECISION NOT NULL DEFAULT 0,
  qc_status TEXT NOT NULL DEFAULT 'PENDING',
  status TEXT NOT NULL DEFAULT 'REQUESTED',
  source_shipment_id TEXT UNIQUE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS domain_events (
  id TEXT PRIMARY KEY,
  event_id TEXT NOT NULL UNIQUE,
  tenant_id TEXT NOT NULL,
  topic TEXT NOT NULL,
  partition_key TEXT NOT NULL,
  event_type TEXT NOT NULL,
  source_module TEXT NOT NULL,
  summary TEXT NOT NULL,
  payload JSONB NOT NULL DEFAULT '{}'::jsonb,
  status TEXT NOT NULL DEFAULT 'PENDING',
  attempts INTEGER NOT NULL DEFAULT 0,
  last_error TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  published_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_domain_events_tenant_topic ON domain_events (tenant_id, topic, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_domain_events_status ON domain_events (status, created_at);

CREATE TABLE IF NOT EXISTS processed_events (
  id TEXT PRIMARY KEY,
  event_id TEXT NOT NULL,
  consumer_group TEXT NOT NULL,
  processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_processed_event_group UNIQUE (event_id, consumer_group)
);

CREATE TABLE IF NOT EXISTS rf_sessions (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  mode TEXT NOT NULL,
  reference_id TEXT NOT NULL,
  reference_number TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  operator_id TEXT NOT NULL,
  operator_email TEXT NOT NULL,
  scanned_lines JSONB NOT NULL DEFAULT '{}'::jsonb,
  scanned_serials JSONB NOT NULL DEFAULT '[]'::jsonb,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  locked_until TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS password_reset_tokens (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  user_id TEXT NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Note: Full 39-table Drizzle schema is managed via `npx drizzle-kit push --config=src/db/drizzle.config.ts`.
