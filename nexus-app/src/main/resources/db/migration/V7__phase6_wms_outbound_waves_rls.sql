-- Phase 6: WMS Outbound Wave Picking, Packing, Dispatch + RLS

CREATE TABLE wms.picking_waves (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    wave_number VARCHAR(60) NOT NULL,
    facility_id UUID NOT NULL,
    zone VARCHAR(60),
    order_count INT NOT NULL DEFAULT 0,
    status VARCHAR(30) NOT NULL DEFAULT 'PLANNED',
    released_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE wms.picking_waves ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_wms_wave_isolation ON wms.picking_waves
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);
