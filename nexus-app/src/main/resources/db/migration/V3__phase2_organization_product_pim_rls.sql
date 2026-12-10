-- Phase 2: Organization, Facilities, Locations, Product, PIM + PostgreSQL RLS

CREATE TABLE organization.facilities (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(150) NOT NULL,
    facility_type VARCHAR(40) NOT NULL DEFAULT 'WAREHOUSE',
    region VARCHAR(80),
    timezone VARCHAR(60) NOT NULL DEFAULT 'UTC',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_org_fac_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE organization.locations (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    facility_id UUID NOT NULL REFERENCES organization.facilities(id) ON DELETE CASCADE,
    zone VARCHAR(60) NOT NULL,
    aisle VARCHAR(40),
    bin_code VARCHAR(60) NOT NULL,
    storage_type VARCHAR(40) NOT NULL DEFAULT 'PICKABLE',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_org_loc_tenant_fac_bin UNIQUE (tenant_id, facility_id, bin_code)
);

CREATE TABLE product.products (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    sku VARCHAR(80) NOT NULL,
    name VARCHAR(180) NOT NULL,
    category VARCHAR(80),
    uom VARCHAR(20) NOT NULL DEFAULT 'EA',
    barcode VARCHAR(80),
    unit_price NUMERIC(15, 2) NOT NULL DEFAULT 0,
    cost_price NUMERIC(15, 2) NOT NULL DEFAULT 0,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_product_tenant_sku UNIQUE (tenant_id, sku)
);

CREATE TABLE pim.catalog_listings (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    product_id UUID NOT NULL REFERENCES product.products(id) ON DELETE CASCADE,
    channel VARCHAR(60) NOT NULL,
    completeness_pct INT NOT NULL DEFAULT 100,
    approval_status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE organization.facilities ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_org_fac_isolation ON organization.facilities
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE organization.locations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_org_loc_isolation ON organization.locations
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE product.products ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_product_isolation ON product.products
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE pim.catalog_listings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_pim_isolation ON pim.catalog_listings
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
