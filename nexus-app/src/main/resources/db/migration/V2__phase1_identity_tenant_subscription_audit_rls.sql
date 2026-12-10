-- Phase 1: Tenant, Subscription Entitlements, Identity & RBAC, Audit Trail, and PostgreSQL RLS

CREATE TABLE tenant.tenants (
    id UUID PRIMARY KEY,
    code VARCHAR(60) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    primary_color VARCHAR(20) DEFAULT '#1A73E8',
    custom_domain VARCHAR(180),
    timezone VARCHAR(60) NOT NULL DEFAULT 'UTC',
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE platform.subscription_plans (
    id UUID PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    monthly_price NUMERIC(12, 2) NOT NULL,
    monthly_order_quota INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE platform.tenant_subscriptions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL UNIQUE REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    plan_code VARCHAR(40) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE platform.tenant_module_entitlements (
    subscription_id UUID NOT NULL REFERENCES platform.tenant_subscriptions(id) ON DELETE CASCADE,
    module_code VARCHAR(60) NOT NULL,
    PRIMARY KEY (subscription_id, module_code)
);

CREATE TABLE identity.roles (
    id UUID PRIMARY KEY,
    tenant_id UUID REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    description VARCHAR(255),
    system_role BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX idx_identity_role_tenant_name
    ON identity.roles(COALESCE(tenant_id, '00000000-0000-0000-0000-000000000000'::UUID), name);

CREATE TABLE identity.role_permissions (
    role_id UUID NOT NULL REFERENCES identity.roles(id) ON DELETE CASCADE,
    permission VARCHAR(100) NOT NULL,
    PRIMARY KEY (role_id, permission)
);

CREATE TABLE identity.users (
    id UUID PRIMARY KEY,
    tenant_id UUID REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    email VARCHAR(160) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    super_admin BOOLEAN NOT NULL DEFAULT FALSE,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    last_login_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(120),
    updated_by VARCHAR(120),
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_identity_user_tenant ON identity.users(tenant_id);

CREATE TABLE identity.user_roles (
    user_id UUID NOT NULL REFERENCES identity.users(id) ON DELETE CASCADE,
    role_id UUID NOT NULL REFERENCES identity.roles(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE identity.refresh_tokens (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES identity.users(id) ON DELETE CASCADE,
    tenant_id UUID REFERENCES tenant.tenants(id) ON DELETE CASCADE,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    family_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    replaced_by_hash VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_identity_rt_family ON identity.refresh_tokens(family_id);

CREATE TABLE audit.audit_events (
    id UUID PRIMARY KEY,
    tenant_id UUID,
    actor_id UUID,
    actor_username VARCHAR(120) NOT NULL,
    category VARCHAR(40) NOT NULL,
    action VARCHAR(100) NOT NULL,
    resource_type VARCHAR(80),
    resource_id VARCHAR(80),
    correlation_id UUID,
    details TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_audit_tenant_created ON audit.audit_events(tenant_id, created_at DESC);

-- PostgreSQL Row-Level Security (RLS) for tenant-owned tables when app.tenant_id is bound
ALTER TABLE platform.tenant_subscriptions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_sub_isolation ON platform.tenant_subscriptions
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE audit.audit_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_audit_isolation ON audit.audit_events
    USING (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (current_setting('app.tenant_id', true) IS NULL OR current_setting('app.tenant_id', true) = '' OR tenant_id = current_setting('app.tenant_id', true)::uuid);

-- Seed Subscription Plans
INSERT INTO platform.subscription_plans (id, code, name, monthly_price, monthly_order_quota) VALUES
('20000000-0000-0000-0000-000000000001', 'STARTER', 'Starter Supply Chain', 1200.00, 10000),
('20000000-0000-0000-0000-000000000002', 'GROWTH', 'Growth Omnichannel', 4900.00, 100000),
('20000000-0000-0000-0000-000000000003', 'ENTERPRISE', 'Enterprise AI & 3PL Suite', 14500.00, 1000000);

-- Seed System Roles
INSERT INTO identity.roles (id, tenant_id, name, description, system_role) VALUES
('10000000-0000-0000-0000-000000000001', NULL, 'PLATFORM_SUPER_ADMIN', 'Platform-wide SaaS administrator', TRUE),
('10000000-0000-0000-0000-000000000002', NULL, 'TENANT_ADMIN', 'Tenant administrator with full tenant permissions', TRUE),
('10000000-0000-0000-0000-000000000003', NULL, 'OPERATIONS_MANAGER', 'OMS, Inventory, Warehouse, and Analytics manager', TRUE),
('10000000-0000-0000-0000-000000000004', NULL, 'WAREHOUSE_MANAGER', 'Warehouse execution manager', TRUE),
('10000000-0000-0000-0000-000000000005', NULL, 'INVENTORY_MANAGER', 'Inventory ledger and adjustment manager', TRUE),
('10000000-0000-0000-0000-000000000006', NULL, 'FINANCE_MANAGER', 'Billing and settlement reconciliation manager', TRUE),
('10000000-0000-0000-0000-000000000007', NULL, 'READ_ONLY_ANALYST', 'Read-only operational analyst', TRUE);

INSERT INTO identity.role_permissions (role_id, permission) VALUES
('10000000-0000-0000-0000-000000000001', 'platform.tenant.manage'),
('10000000-0000-0000-0000-000000000001', 'platform.subscription.manage'),
('10000000-0000-0000-0000-000000000001', 'audit.log.view'),

('10000000-0000-0000-0000-000000000002', 'tenant.settings.manage'),
('10000000-0000-0000-0000-000000000002', 'tenant.users.manage'),
('10000000-0000-0000-0000-000000000002', 'audit.log.view'),
('10000000-0000-0000-0000-000000000002', 'org.facility.view'),
('10000000-0000-0000-0000-000000000002', 'org.facility.manage'),
('10000000-0000-0000-0000-000000000002', 'inventory.stock.view'),
('10000000-0000-0000-0000-000000000002', 'inventory.stock.adjust'),
('10000000-0000-0000-0000-000000000002', 'inventory.stock.transfer'),
('10000000-0000-0000-0000-000000000002', 'inventory.stock.reserve'),
('10000000-0000-0000-0000-000000000002', 'oms.order.view'),
('10000000-0000-0000-0000-000000000002', 'oms.order.create'),
('10000000-0000-0000-0000-000000000002', 'oms.order.allocate'),
('10000000-0000-0000-0000-000000000002', 'oms.order.cancel'),
('10000000-0000-0000-0000-000000000002', 'warehouse.receiving.create'),
('10000000-0000-0000-0000-000000000002', 'warehouse.receiving.approve'),
('10000000-0000-0000-0000-000000000002', 'warehouse.picking.execute'),
('10000000-0000-0000-0000-000000000002', 'reconciliation.settlement.approve'),
('10000000-0000-0000-0000-000000000002', 'analytics.report.view'),

('10000000-0000-0000-0000-000000000003', 'oms.order.view'),
('10000000-0000-0000-0000-000000000003', 'oms.order.create'),
('10000000-0000-0000-0000-000000000003', 'oms.order.allocate'),
('10000000-0000-0000-0000-000000000003', 'inventory.stock.view'),
('10000000-0000-0000-0000-000000000003', 'analytics.report.view'),

('10000000-0000-0000-0000-000000000004', 'warehouse.receiving.create'),
('10000000-0000-0000-0000-000000000004', 'warehouse.receiving.approve'),
('10000000-0000-0000-0000-000000000004', 'warehouse.picking.execute'),
('10000000-0000-0000-0000-000000000004', 'inventory.stock.view'),

('10000000-0000-0000-0000-000000000005', 'inventory.stock.view'),
('10000000-0000-0000-0000-000000000005', 'inventory.stock.adjust'),
('10000000-0000-0000-0000-000000000005', 'inventory.stock.transfer'),
('10000000-0000-0000-0000-000000000005', 'inventory.stock.reserve'),

('10000000-0000-0000-0000-000000000006', 'reconciliation.settlement.approve'),
('10000000-0000-0000-0000-000000000006', 'analytics.report.view'),

('10000000-0000-0000-0000-000000000007', 'oms.order.view'),
('10000000-0000-0000-0000-000000000007', 'inventory.stock.view'),
('10000000-0000-0000-0000-000000000007', 'analytics.report.view');
