-- Phase 12: Stitch & Vinculum/Manhattan Enterprise UI Extensions + RLS

CREATE TABLE oms.sourcing_rules (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    priority INTEGER NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(150) NOT NULL,
    scope VARCHAR(200) NOT NULL,
    split_policy VARCHAR(120) NOT NULL,
    safety_buffer_pct INTEGER NOT NULL DEFAULT 5,
    max_split_shipments INTEGER NOT NULL DEFAULT 2,
    cost_weight INTEGER NOT NULL DEFAULT 50,
    sla_weight INTEGER NOT NULL DEFAULT 50,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE oms.channel_buffers (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    channel_name VARCHAR(100) NOT NULL,
    allocation_pct INTEGER NOT NULL DEFAULT 30,
    safety_buffer_units INTEGER NOT NULL DEFAULT 10,
    max_daily_cap INTEGER NOT NULL DEFAULT 300,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE oms.order_exceptions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    order_number VARCHAR(60) NOT NULL,
    customer_name VARCHAR(150) NOT NULL,
    issue_type VARCHAR(80) NOT NULL,
    sku VARCHAR(80) NOT NULL,
    quantity INTEGER NOT NULL DEFAULT 1,
    shipping_address VARCHAR(255) NOT NULL,
    status VARCHAR(40) NOT NULL DEFAULT 'EXCEPTION',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE inventory.lot_quarantines (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    lot_number VARCHAR(80) NOT NULL,
    sku VARCHAR(80) NOT NULL,
    reason VARCHAR(255),
    quarantined BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.yard_dock_appointments (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    door_code VARCHAR(40) NOT NULL,
    trailer_carrier VARCHAR(150) NOT NULL,
    direction_ref VARCHAR(120) NOT NULL,
    dwell_minutes INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(40) NOT NULL DEFAULT 'YARD_WAITING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.replenishment_tasks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    sku VARCHAR(80) NOT NULL,
    product_name VARCHAR(180) NOT NULL,
    from_bin VARCHAR(60) NOT NULL,
    to_bin VARCHAR(60) NOT NULL,
    quantity INTEGER NOT NULL,
    min_threshold INTEGER NOT NULL,
    priority VARCHAR(30) NOT NULL DEFAULT 'HIGH',
    status VARCHAR(30) NOT NULL DEFAULT 'QUEUED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.cross_dock_tasks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    asn_number VARCHAR(60) NOT NULL,
    inbound_door VARCHAR(40) NOT NULL,
    outbound_wave VARCHAR(60) NOT NULL,
    outbound_door VARCHAR(40) NOT NULL,
    sku VARCHAR(80) NOT NULL,
    quantity INTEGER NOT NULL,
    status VARCHAR(40) NOT NULL DEFAULT 'READY_FOR_TRANSFER',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.kit_work_orders (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    work_order_no VARCHAR(60) NOT NULL,
    kit_sku VARCHAR(80) NOT NULL,
    components_desc VARCHAR(255) NOT NULL,
    target_qty INTEGER NOT NULL,
    completed_qty INTEGER NOT NULL DEFAULT 0,
    vas_type VARCHAR(120) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'IN_PROGRESS',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.scan_devices (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    device_code VARCHAR(60) NOT NULL,
    model VARCHAR(120) NOT NULL,
    category VARCHAR(100) NOT NULL,
    warehouse_code VARCHAR(60) NOT NULL,
    auto_enter BOOLEAN NOT NULL DEFAULT TRUE,
    beep_volume VARCHAR(20) NOT NULL DEFAULT 'High',
    status VARCHAR(30) NOT NULL DEFAULT 'ONLINE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE wms.scan_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    barcode VARCHAR(120) NOT NULL,
    workflow_mode VARCHAR(40) NOT NULL,
    sku VARCHAR(80),
    location_code VARCHAR(80),
    device_code VARCHAR(60),
    status VARCHAR(30) NOT NULL DEFAULT 'VERIFIED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE logistics.freight_invoices (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    invoice_bol VARCHAR(100) NOT NULL,
    carrier_lane VARCHAR(150) NOT NULL,
    quoted_amount NUMERIC(15, 2) NOT NULL,
    billed_amount NUMERIC(15, 2) NOT NULL,
    audit_status VARCHAR(40) NOT NULL DEFAULT 'VARIANCE_DETECTED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE logistics.ndr_cases (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    awb_number VARCHAR(80) NOT NULL,
    order_number VARCHAR(60) NOT NULL,
    carrier VARCHAR(100) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 1,
    customer_phone VARCHAR(40),
    status VARCHAR(40) NOT NULL DEFAULT 'NDR_OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE logistics.trade_docs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    shipment_ref VARCHAR(120) NOT NULL,
    trade_lane VARCHAR(100) NOT NULL,
    hs_code VARCHAR(40) NOT NULL,
    declared_value NUMERIC(15, 2) NOT NULL,
    ewaybill_number VARCHAR(80) NOT NULL DEFAULT 'PENDING',
    status VARCHAR(40) NOT NULL DEFAULT 'PENDING_EWAYBILL',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE marketplace.listing_health (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    sku VARCHAR(80) NOT NULL,
    channel VARCHAR(80) NOT NULL,
    listing_id VARCHAR(80) NOT NULL,
    price NUMERIC(15, 2) NOT NULL,
    error_message VARCHAR(255),
    status VARCHAR(30) NOT NULL DEFAULT 'SYNCED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE reconciliation.three_pl_rate_cards (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    client_name VARCHAR(150) NOT NULL,
    storage_pallet_day NUMERIC(10, 2) NOT NULL DEFAULT 1.25,
    inbound_per_carton NUMERIC(10, 2) NOT NULL DEFAULT 0.85,
    pick_pack_order NUMERIC(10, 2) NOT NULL DEFAULT 2.10,
    vas_label NUMERIC(10, 2) NOT NULL DEFAULT 0.35,
    accrued_month NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE procurement.asn_submissions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    po_number VARCHAR(60) NOT NULL,
    asn_number VARCHAR(60) NOT NULL,
    sscc18 VARCHAR(40) NOT NULL,
    destination VARCHAR(120) NOT NULL,
    units INTEGER NOT NULL,
    cartons INTEGER NOT NULL,
    carrier VARCHAR(100) NOT NULL,
    eta_date VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ASN_SUBMITTED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE oms.sourcing_rules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_sr_isolation ON oms.sourcing_rules USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE oms.channel_buffers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_cb_isolation ON oms.channel_buffers USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE oms.order_exceptions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_oms_oe_isolation ON oms.order_exceptions USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE inventory.lot_quarantines ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_inv_lq_isolation ON inventory.lot_quarantines USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.yard_dock_appointments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_yd_isolation ON wms.yard_dock_appointments USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.replenishment_tasks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_rep_isolation ON wms.replenishment_tasks USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.cross_dock_tasks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_xd_isolation ON wms.cross_dock_tasks USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.kit_work_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_kit_isolation ON wms.kit_work_orders USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.scan_devices ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_sd_isolation ON wms.scan_devices USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE wms.scan_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_se_isolation ON wms.scan_events USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE logistics.freight_invoices ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_fi_isolation ON logistics.freight_invoices USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE logistics.ndr_cases ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_ndr_isolation ON logistics.ndr_cases USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE logistics.trade_docs ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_log_td_isolation ON logistics.trade_docs USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE marketplace.listing_health ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_mkt_lh_isolation ON marketplace.listing_health USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE reconciliation.three_pl_rate_cards ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_rec_3plrc_isolation ON reconciliation.three_pl_rate_cards USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE procurement.asn_submissions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_proc_asn_isolation ON procurement.asn_submissions USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid) WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
