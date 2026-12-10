-- Phase 4: Procurement (Suppliers, Purchase Orders, 3-Way Match) + WMS Inbound GRN + RLS

CREATE TABLE procurement.suppliers (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(160),
    lead_time_days INT NOT NULL DEFAULT 7,
    on_time_rate NUMERIC(5, 2) NOT NULL DEFAULT 96.00,
    quality_score NUMERIC(5, 2) NOT NULL DEFAULT 98.00,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_proc_sup_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE procurement.purchase_orders (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    po_number VARCHAR(60) NOT NULL,
    supplier_id UUID NOT NULL REFERENCES procurement.suppliers(id),
    supplier_name VARCHAR(150) NOT NULL,
    location_id UUID NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    total_amount NUMERIC(15, 2) NOT NULL DEFAULT 0,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    expected_delivery DATE,
    invoice_number VARCHAR(80),
    invoice_amount NUMERIC(15, 2),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_proc_po_tenant_num UNIQUE (tenant_id, po_number)
);

CREATE TABLE procurement.po_items (
    id UUID PRIMARY KEY,
    purchase_order_id UUID NOT NULL REFERENCES procurement.purchase_orders(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    product_name VARCHAR(150) NOT NULL,
    ordered_qty NUMERIC(18, 4) NOT NULL,
    received_qty NUMERIC(18, 4) NOT NULL DEFAULT 0,
    unit_cost NUMERIC(15, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.goods_receipts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    grn_number VARCHAR(60) NOT NULL,
    po_number VARCHAR(60),
    facility_id UUID NOT NULL,
    sku VARCHAR(80) NOT NULL,
    received_qty NUMERIC(18, 4) NOT NULL,
    putaway_bin VARCHAR(60),
    status VARCHAR(30) NOT NULL DEFAULT 'RECEIVED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE procurement.suppliers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_proc_sup_isolation ON procurement.suppliers
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE procurement.purchase_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_proc_po_isolation ON procurement.purchase_orders
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.goods_receipts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_grn_isolation ON wms.goods_receipts
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
