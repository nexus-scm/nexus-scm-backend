-- Phase 3: Inventory Ledger, Stock Balances, Atomic Reservations, Transfers + RLS

CREATE TABLE inventory.stock_balances (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    location_id UUID NOT NULL,
    lot_number VARCHAR(80),
    expiry_date DATE,
    on_hand_quantity NUMERIC(18, 4) NOT NULL DEFAULT 0,
    reserved_quantity NUMERIC(18, 4) NOT NULL DEFAULT 0,
    reorder_point NUMERIC(18, 4) NOT NULL DEFAULT 10,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_inv_balance_tenant_sku_loc UNIQUE (tenant_id, sku_id, location_id)
);
CREATE INDEX idx_inv_bal_tenant_sku ON inventory.stock_balances(tenant_id, sku);

CREATE TABLE inventory.ledger_entries (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    stock_balance_id UUID NOT NULL REFERENCES inventory.stock_balances(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    location_id UUID NOT NULL,
    movement_type VARCHAR(30) NOT NULL,
    quantity_delta NUMERIC(18, 4) NOT NULL,
    reference_type VARCHAR(60),
    reference_id VARCHAR(80),
    reason VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_inv_ledger_tenant_sku ON inventory.ledger_entries(tenant_id, sku, created_at DESC);

CREATE TABLE inventory.reservations (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    order_id UUID NOT NULL,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    location_id UUID NOT NULL,
    quantity NUMERIC(18, 4) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_inv_res_tenant_order ON inventory.reservations(tenant_id, order_id);

CREATE TABLE inventory.transfers (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    transfer_number VARCHAR(60) NOT NULL,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    from_location_id UUID NOT NULL,
    to_location_id UUID NOT NULL,
    quantity NUMERIC(18, 4) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE inventory.stock_balances ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_inv_bal_isolation ON inventory.stock_balances
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE inventory.ledger_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_inv_ledger_isolation ON inventory.ledger_entries
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE inventory.reservations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_inv_res_isolation ON inventory.reservations
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE inventory.transfers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_inv_trf_isolation ON inventory.transfers
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
