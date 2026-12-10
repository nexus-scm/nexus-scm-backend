-- Phase 8-10: Returns, Reconciliation, 3PL, Workflow, Integration, Notifications + RLS

CREATE TABLE oms.return_requests (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    rma_number VARCHAR(60) NOT NULL,
    order_id UUID NOT NULL,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    location_id UUID NOT NULL,
    quantity NUMERIC(18, 4) NOT NULL,
    refund_amount NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    reason VARCHAR(255),
    status VARCHAR(30) NOT NULL DEFAULT 'REQUESTED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_oms_rma_tenant_number UNIQUE (tenant_id, rma_number)
);

CREATE TABLE reconciliation.settlements (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    settlement_ref VARCHAR(80) NOT NULL,
    settlement_type VARCHAR(40) NOT NULL,
    partner_name VARCHAR(120) NOT NULL,
    gross_amount NUMERIC(15, 2) NOT NULL,
    fee_amount NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    net_amount NUMERIC(15, 2) NOT NULL,
    variance_amount NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    approved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_rec_settlement_tenant_ref UNIQUE (tenant_id, settlement_ref)
);

CREATE TABLE reconciliation.three_pl_clients (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    client_code VARCHAR(60) NOT NULL,
    client_name VARCHAR(150) NOT NULL,
    storage_rate_per_pallet NUMERIC(10, 2) NOT NULL DEFAULT 30.00,
    pick_pack_rate_per_order NUMERIC(10, 2) NOT NULL DEFAULT 2.00,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_rec_3pl_tenant_code UNIQUE (tenant_id, client_code)
);

CREATE TABLE workflow.rules (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    name VARCHAR(150) NOT NULL,
    trigger_event VARCHAR(80) NOT NULL,
    condition_expr VARCHAR(500),
    action_type VARCHAR(80) NOT NULL,
    approval_stage VARCHAR(80),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    execution_count BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE integration.webhooks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    target_url VARCHAR(500) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE platform.notifications (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    title VARCHAR(160) NOT NULL,
    category VARCHAR(60) NOT NULL,
    read_flag BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_oms_rma_tenant_status ON oms.return_requests (tenant_id, status);
CREATE INDEX idx_rec_settlement_tenant_status ON reconciliation.settlements (tenant_id, status);
CREATE INDEX idx_wf_rules_tenant_trigger ON workflow.rules (tenant_id, trigger_event);
CREATE INDEX idx_int_webhooks_tenant_event ON integration.webhooks (tenant_id, event_type);
CREATE INDEX idx_plt_notifications_tenant_read ON platform.notifications (tenant_id, read_flag);

ALTER TABLE oms.return_requests ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_rma_isolation ON oms.return_requests
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE reconciliation.settlements ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_rec_set_isolation ON reconciliation.settlements
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE reconciliation.three_pl_clients ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_rec_3pl_isolation ON reconciliation.three_pl_clients
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE workflow.rules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wf_rules_isolation ON workflow.rules
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE integration.webhooks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_int_web_isolation ON integration.webhooks
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE platform.notifications ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_plt_notif_isolation ON platform.notifications
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
