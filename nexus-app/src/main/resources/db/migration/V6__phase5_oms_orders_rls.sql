-- Phase 5: Order Management System (OMS) + Channel Deduplication + PostgreSQL RLS

CREATE TABLE oms.sales_orders (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    order_number VARCHAR(60) NOT NULL,
    external_order_id VARCHAR(100),
    channel VARCHAR(40) NOT NULL DEFAULT 'DIRECT',
    customer_name VARCHAR(150) NOT NULL,
    location_id UUID,
    status VARCHAR(30) NOT NULL DEFAULT 'NEW',
    total_amount NUMERIC(15, 2) NOT NULL DEFAULT 0,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    exception_reason VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_oms_order_tenant_num UNIQUE (tenant_id, order_number)
);

CREATE UNIQUE INDEX idx_oms_channel_dedup
    ON oms.sales_orders(tenant_id, channel, external_order_id)
    WHERE external_order_id IS NOT NULL;

CREATE INDEX idx_oms_order_tenant_status ON oms.sales_orders(tenant_id, status);

CREATE TABLE oms.order_lines (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES oms.sales_orders(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    product_name VARCHAR(150) NOT NULL,
    quantity NUMERIC(18, 4) NOT NULL,
    allocated_qty NUMERIC(18, 4) NOT NULL DEFAULT 0,
    unit_price NUMERIC(15, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE oms.sales_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_order_isolation ON oms.sales_orders
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
