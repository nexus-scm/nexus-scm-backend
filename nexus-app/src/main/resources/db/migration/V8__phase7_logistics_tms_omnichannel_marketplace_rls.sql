-- Phase 7: Logistics, TMS, Omnichannel Store Ops, Marketplace Connectors + RLS

CREATE TABLE logistics.carriers (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(150) NOT NULL,
    service_level VARCHAR(60) NOT NULL DEFAULT 'STANDARD',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_log_carrier_tenant_code UNIQUE (tenant_id, code)
);

CREATE TABLE logistics.shipments (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    order_id UUID NOT NULL,
    carrier_id UUID NOT NULL REFERENCES logistics.carriers(id),
    awb_number VARCHAR(80) NOT NULL,
    manifest_number VARCHAR(80),
    status VARCHAR(30) NOT NULL DEFAULT 'CREATED',
    ndr_reason VARCHAR(255),
    reverse_pickup BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_log_ship_tenant_awb UNIQUE (tenant_id, awb_number)
);

CREATE TABLE logistics.freight_loads (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    load_number VARCHAR(60) NOT NULL,
    carrier_code VARCHAR(60) NOT NULL,
    origin_facility_id UUID NOT NULL,
    destination_region VARCHAR(80) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PLANNED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE oms.store_fulfillment_tasks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    ticket_number VARCHAR(60) NOT NULL,
    order_id UUID NOT NULL,
    store_facility_id UUID NOT NULL,
    fulfillment_mode VARCHAR(30) NOT NULL DEFAULT 'BOPIS',
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE marketplace.connectors (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    channel_code VARCHAR(60) NOT NULL,
    store_name VARCHAR(150) NOT NULL,
    sync_inventory BOOLEAN NOT NULL DEFAULT TRUE,
    sync_orders BOOLEAN NOT NULL DEFAULT TRUE,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE logistics.carriers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_car_isolation ON logistics.carriers
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE logistics.shipments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_ship_isolation ON logistics.shipments
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE logistics.freight_loads ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_load_isolation ON logistics.freight_loads
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE oms.store_fulfillment_tasks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_store_isolation ON oms.store_fulfillment_tasks
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE marketplace.connectors ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_mkt_conn_isolation ON marketplace.connectors
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
