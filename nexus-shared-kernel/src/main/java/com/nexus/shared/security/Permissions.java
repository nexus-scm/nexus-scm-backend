package com.nexus.shared.security;

/**
 * Canonical granular permissions aligned with Nexus SCM Cloud RBAC & Data Scopes.
 */
public final class Permissions {

    private Permissions() {
    }

    public static final String PLATFORM_TENANT_MANAGE = "platform.tenant.manage";
    public static final String PLATFORM_SUBSCRIPTION_MANAGE = "platform.subscription.manage";

    public static final String TENANT_SETTINGS_MANAGE = "tenant.settings.manage";
    public static final String TENANT_USERS_MANAGE = "tenant.users.manage";
    public static final String AUDIT_LOG_VIEW = "audit.log.view";

    public static final String ORG_FACILITY_VIEW = "org.facility.view";
    public static final String ORG_FACILITY_MANAGE = "org.facility.manage";

    public static final String INVENTORY_STOCK_VIEW = "inventory.stock.view";
    public static final String INVENTORY_STOCK_ADJUST = "inventory.stock.adjust";
    public static final String INVENTORY_STOCK_TRANSFER = "inventory.stock.transfer";
    public static final String INVENTORY_STOCK_RESERVE = "inventory.stock.reserve";

    public static final String OMS_ORDER_VIEW = "oms.order.view";
    public static final String OMS_ORDER_CREATE = "oms.order.create";
    public static final String OMS_ORDER_ALLOCATE = "oms.order.allocate";
    public static final String OMS_ORDER_CANCEL = "oms.order.cancel";

    public static final String WAREHOUSE_RECEIVING_CREATE = "warehouse.receiving.create";
    public static final String WAREHOUSE_RECEIVING_APPROVE = "warehouse.receiving.approve";
    public static final String WAREHOUSE_PICKING_EXECUTE = "warehouse.picking.execute";

    public static final String RECONCILIATION_SETTLEMENT_APPROVE = "reconciliation.settlement.approve";
    public static final String ANALYTICS_REPORT_VIEW = "analytics.report.view";
}
