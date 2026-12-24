-- ============================================================================
-- Nexus SCM Cloud — Flyway V1 PostgreSQL 16 Schema (All 39 Tables)
-- Strict tenant_id isolation, composite indexes, optimistic locking (version),
-- CHECK constraints (on_hand >= 0, reserved >= 0, reserved <= on_hand).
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

CREATE TABLE IF NOT EXISTS dashboard_layouts (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  user_id TEXT NOT NULL,
  widgets JSONB NOT NULL DEFAULT '[]'::jsonb,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_dashboard_layout_tenant_user UNIQUE (tenant_id, user_id)
);

CREATE TABLE IF NOT EXISTS notifications (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  title TEXT NOT NULL,
  message TEXT NOT NULL,
  type TEXT NOT NULL,
  entity_type TEXT NOT NULL,
  entity_id TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_notifications_tenant_status ON notifications (tenant_id, status);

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

CREATE TABLE IF NOT EXISTS bin_locations (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  zone TEXT NOT NULL,
  aisle TEXT NOT NULL,
  bin TEXT NOT NULL,
  type TEXT NOT NULL DEFAULT 'PICK_FACE',
  capacity_pct INTEGER NOT NULL DEFAULT 50,
  sku_assigned TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_bin_locations_tenant_wh ON bin_locations (tenant_id, warehouse_id);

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

CREATE TABLE IF NOT EXISTS lot_batches (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  lot_number TEXT NOT NULL,
  sku TEXT NOT NULL,
  product_name TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  bin_location TEXT NOT NULL,
  mfg_date TEXT NOT NULL,
  expiry_date TEXT NOT NULL,
  qty_on_hand INTEGER NOT NULL DEFAULT 0,
  serial_tracking BOOLEAN NOT NULL DEFAULT FALSE,
  serials JSONB NOT NULL DEFAULT '[]'::jsonb,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_lot_batches_tenant_sku ON lot_batches (tenant_id, sku);

CREATE TABLE IF NOT EXISTS product_bundles (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  kit_sku TEXT NOT NULL,
  name TEXT NOT NULL,
  channel_price DOUBLE PRECISION NOT NULL DEFAULT 0,
  warehouse_id TEXT NOT NULL,
  components JSONB NOT NULL DEFAULT '[]'::jsonb,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_bundles_tenant_kitsku UNIQUE (tenant_id, kit_sku)
);

CREATE TABLE IF NOT EXISTS cycle_count_tasks (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  task_number TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  bin_location TEXT NOT NULL,
  sku TEXT NOT NULL,
  system_qty INTEGER NOT NULL DEFAULT 0,
  counted_qty INTEGER,
  assigned_to TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_cycle_counts_tenant_status ON cycle_count_tasks (tenant_id, status);

CREATE TABLE IF NOT EXISTS stock_movements (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  sku TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  movement_type TEXT NOT NULL,
  qty_delta INTEGER NOT NULL,
  reference_type TEXT NOT NULL,
  reference_id TEXT NOT NULL,
  reason TEXT NOT NULL,
  actor_email TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_stock_movements_tenant_sku ON stock_movements (tenant_id, sku, created_at DESC);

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

CREATE TABLE IF NOT EXISTS sales_order_lines (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  order_id TEXT NOT NULL REFERENCES sales_orders(id) ON DELETE CASCADE,
  sku TEXT NOT NULL,
  name TEXT NOT NULL,
  qty INTEGER NOT NULL,
  allocated INTEGER NOT NULL DEFAULT 0,
  price DOUBLE PRECISION NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_order_lines_tenant_order ON sales_order_lines (tenant_id, order_id);

CREATE TABLE IF NOT EXISTS order_timeline (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  order_id TEXT NOT NULL REFERENCES sales_orders(id) ON DELETE CASCADE,
  event_type TEXT NOT NULL,
  message TEXT NOT NULL,
  actor TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_order_timeline_tenant_order ON order_timeline (tenant_id, order_id);

CREATE TABLE IF NOT EXISTS inbound_grns (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  grn_number TEXT NOT NULL,
  po_number TEXT NOT NULL,
  supplier TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  sku TEXT NOT NULL,
  received_qty INTEGER NOT NULL DEFAULT 0,
  expected_qty INTEGER NOT NULL DEFAULT 0,
  dock TEXT NOT NULL,
  putaway_bin TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'RECEIVED',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_inbound_grns_tenant_wh ON inbound_grns (tenant_id, warehouse_id);

CREATE TABLE IF NOT EXISTS picking_waves (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  wave_number TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  zone TEXT NOT NULL,
  order_ids JSONB NOT NULL DEFAULT '[]'::jsonb,
  units INTEGER NOT NULL DEFAULT 0,
  picker_team TEXT NOT NULL,
  progress_pct INTEGER NOT NULL DEFAULT 0,
  strategy TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'NEW',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_picking_waves_tenant_wh ON picking_waves (tenant_id, warehouse_id);

CREATE TABLE IF NOT EXISTS yard_appointments (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  appointment_number TEXT NOT NULL,
  carrier TEXT NOT NULL,
  trailer_id TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  dock TEXT NOT NULL,
  type TEXT NOT NULL,
  scheduled_time TEXT NOT NULL,
  po_or_manifest TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'SCHEDULED',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_yard_appointments_tenant_wh ON yard_appointments (tenant_id, warehouse_id);

CREATE TABLE IF NOT EXISTS carrier_rate_cards (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  carrier TEXT NOT NULL,
  service TEXT NOT NULL,
  base_rate DOUBLE PRECISION NOT NULL,
  per_kg_rate DOUBLE PRECISION NOT NULL,
  eta_days INTEGER NOT NULL,
  reliability_pct DOUBLE PRECISION NOT NULL DEFAULT 98.5,
  zones JSONB NOT NULL DEFAULT '[]'::jsonb
);
CREATE INDEX IF NOT EXISTS idx_carrier_rates_tenant ON carrier_rate_cards (tenant_id, carrier);

CREATE TABLE IF NOT EXISTS shipments (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  awb TEXT NOT NULL,
  order_number TEXT NOT NULL,
  carrier TEXT NOT NULL,
  service TEXT NOT NULL,
  manifest TEXT NOT NULL,
  destination TEXT NOT NULL,
  eta TEXT NOT NULL,
  cost DOUBLE PRECISION NOT NULL DEFAULT 0,
  weight_kg DOUBLE PRECISION NOT NULL DEFAULT 1,
  attempts INTEGER NOT NULL DEFAULT 1,
  ndr_reason TEXT,
  manifest_closed BOOLEAN NOT NULL DEFAULT FALSE,
  status TEXT NOT NULL DEFAULT 'IN_TRANSIT',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_shipments_tenant_awb UNIQUE (tenant_id, awb)
);
CREATE INDEX IF NOT EXISTS idx_shipments_tenant_status ON shipments (tenant_id, status);

CREATE TABLE IF NOT EXISTS suppliers (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  code TEXT NOT NULL,
  name TEXT NOT NULL,
  category TEXT NOT NULL,
  lead_time_days INTEGER NOT NULL DEFAULT 7,
  on_time_pct DOUBLE PRECISION NOT NULL DEFAULT 96.0,
  quality_score DOUBLE PRECISION NOT NULL DEFAULT 98.0,
  active_pos INTEGER NOT NULL DEFAULT 0,
  payment_terms TEXT NOT NULL DEFAULT 'NET30',
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_suppliers_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS purchase_orders (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  po_number TEXT NOT NULL,
  supplier TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  sku TEXT NOT NULL,
  qty INTEGER NOT NULL,
  items_count INTEGER NOT NULL DEFAULT 1,
  total_amount DOUBLE PRECISION NOT NULL DEFAULT 0,
  expected_date TEXT NOT NULL,
  match_status TEXT NOT NULL DEFAULT 'PENDING',
  status TEXT NOT NULL DEFAULT 'DRAFT',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_po_tenant_num UNIQUE (tenant_id, po_number)
);

CREATE TABLE IF NOT EXISTS products (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  sku TEXT NOT NULL,
  name TEXT NOT NULL,
  category TEXT NOT NULL,
  brand TEXT NOT NULL,
  unit_price DOUBLE PRECISION NOT NULL DEFAULT 0,
  completeness_pct INTEGER NOT NULL DEFAULT 85,
  channels JSONB NOT NULL DEFAULT '[]'::jsonb,
  last_synced TIMESTAMPTZ,
  status TEXT NOT NULL DEFAULT 'PUBLISHED',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_products_tenant_sku UNIQUE (tenant_id, sku)
);

CREATE TABLE IF NOT EXISTS customers (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  code TEXT NOT NULL,
  name TEXT NOT NULL,
  segment TEXT NOT NULL,
  tier TEXT NOT NULL,
  orders_ytd INTEGER NOT NULL DEFAULT 0,
  credit_limit DOUBLE PRECISION NOT NULL DEFAULT 50000,
  credit_used DOUBLE PRECISION NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_customers_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS store_ops_tasks (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  ticket TEXT NOT NULL,
  order_number TEXT NOT NULL,
  store TEXT NOT NULL,
  customer TEXT NOT NULL,
  type TEXT NOT NULL,
  items INTEGER NOT NULL DEFAULT 1,
  sla_remaining TEXT NOT NULL DEFAULT '45m',
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_store_ops_tenant_status ON store_ops_tasks (tenant_id, status);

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
CREATE INDEX IF NOT EXISTS idx_returns_tenant_status ON returns (tenant_id, status);

CREATE TABLE IF NOT EXISTS settlements (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  ref TEXT NOT NULL,
  channel TEXT NOT NULL,
  period TEXT NOT NULL,
  gross_amount DOUBLE PRECISION NOT NULL,
  fees DOUBLE PRECISION NOT NULL,
  net_payout DOUBLE PRECISION NOT NULL,
  variance DOUBLE PRECISION NOT NULL DEFAULT 0,
  dispute_note TEXT,
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_settlements_tenant_status ON settlements (tenant_id, status);

CREATE TABLE IF NOT EXISTS three_pl_bills (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  client TEXT NOT NULL,
  warehouse_id TEXT NOT NULL,
  pallets INTEGER NOT NULL DEFAULT 0,
  orders_picked INTEGER NOT NULL DEFAULT 0,
  storage_fee DOUBLE PRECISION NOT NULL DEFAULT 0,
  pick_pack_fee DOUBLE PRECISION NOT NULL DEFAULT 0,
  vas_fee DOUBLE PRECISION NOT NULL DEFAULT 0,
  total DOUBLE PRECISION NOT NULL DEFAULT 0,
  invoice_no TEXT,
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_three_pl_tenant_status ON three_pl_bills (tenant_id, status);

CREATE TABLE IF NOT EXISTS workflow_rules (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  name TEXT NOT NULL,
  trigger_topic TEXT NOT NULL,
  condition_expr TEXT NOT NULL,
  action_type TEXT NOT NULL,
  action_config JSONB NOT NULL DEFAULT '{}'::jsonb,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  executions INTEGER NOT NULL DEFAULT 0,
  version INTEGER NOT NULL DEFAULT 1,
  published_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_workflow_rules_tenant ON workflow_rules (tenant_id, trigger_topic);

CREATE TABLE IF NOT EXISTS workflow_graphs (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL UNIQUE,
  nodes JSONB NOT NULL DEFAULT '[]'::jsonb,
  edges JSONB NOT NULL DEFAULT '[]'::jsonb,
  version INTEGER NOT NULL DEFAULT 1,
  published BOOLEAN NOT NULL DEFAULT FALSE,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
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

CREATE TABLE IF NOT EXISTS webhooks (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  name TEXT NOT NULL,
  url TEXT NOT NULL,
  events JSONB NOT NULL DEFAULT '[]'::jsonb,
  secret TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  latency_ms INTEGER NOT NULL DEFAULT 0,
  last_status_code INTEGER,
  failure_count INTEGER NOT NULL DEFAULT 0,
  last_delivered_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_webhooks_tenant ON webhooks (tenant_id);

CREATE TABLE IF NOT EXISTS api_keys (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  name TEXT NOT NULL,
  key_prefix TEXT NOT NULL,
  key_hash TEXT NOT NULL UNIQUE,
  scopes JSONB NOT NULL DEFAULT '[]'::jsonb,
  last_used_at TIMESTAMPTZ,
  revoked BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_api_keys_tenant ON api_keys (tenant_id);

CREATE TABLE IF NOT EXISTS idempotency_keys (
  id TEXT PRIMARY KEY,
  tenant_id TEXT NOT NULL,
  idempotency_key TEXT NOT NULL,
  method TEXT NOT NULL,
  path TEXT NOT NULL,
  status_code INTEGER NOT NULL,
  response_body JSONB,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_idempotency_tenant_key UNIQUE (tenant_id, idempotency_key)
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
CREATE INDEX IF NOT EXISTS idx_rf_sessions_tenant_ref ON rf_sessions (tenant_id, reference_id, status);
CREATE INDEX IF NOT EXISTS idx_rf_sessions_operator ON rf_sessions (tenant_id, operator_id);

CREATE TABLE IF NOT EXISTS processed_events (
  id TEXT PRIMARY KEY,
  event_id TEXT NOT NULL,
  consumer_group TEXT NOT NULL,
  processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_processed_event_group UNIQUE (event_id, consumer_group)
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
CREATE INDEX IF NOT EXISTS idx_pwd_reset_user ON password_reset_tokens (user_id);
