package com.nexus.scm.core;

import java.util.List;
import java.util.Map;

public final class SecurityConstants {
    private SecurityConstants() {}

    // 6 System Roles
    public static final String ROLE_SUPER_ADMIN = "Platform Super Admin";
    public static final String ROLE_TENANT_ADMIN = "Client Tenant Admin";
    public static final String ROLE_VP_SUPPLY_CHAIN = "VP Supply Chain";
    public static final String ROLE_WAREHOUSE_MANAGER = "Warehouse Manager";
    public static final String ROLE_INVENTORY_CONTROLLER = "Inventory Controller";
    public static final String ROLE_FINANCE_RECONCILIATION = "Finance & Reconciliation";

    public static final List<String> ALL_ROLES = List.of(
            ROLE_SUPER_ADMIN,
            ROLE_TENANT_ADMIN,
            ROLE_VP_SUPPLY_CHAIN,
            ROLE_WAREHOUSE_MANAGER,
            ROLE_INVENTORY_CONTROLLER,
            ROLE_FINANCE_RECONCILIATION
    );

    // 11 Exact RBAC Permission Keys
    public static final String PERM_OMS_READ = "OMS.ORDER.READ";
    public static final String PERM_OMS_CREATE = "OMS.ORDER.CREATE";
    public static final String PERM_OMS_SPLIT = "OMS.ORDER.SPLIT";
    public static final String PERM_IMS_ADJUST = "IMS.INVENTORY.ADJUST";
    public static final String PERM_WMS_WAVE = "WMS.WAVE.RELEASE";
    public static final String PERM_WMS_RF = "WMS.RF.EXECUTE";
    public static final String PERM_TMS_DISPATCH = "TMS.DISPATCH";
    public static final String PERM_BILLING_APPROVE = "BILLING.SETTLEMENT.APPROVE";
    public static final String PERM_WORKFLOW_MANAGE = "WORKFLOW.MANAGE";
    public static final String PERM_USER_MANAGE = "TENANT.USER.MANAGE";
    public static final String PERM_SETTINGS_MANAGE = "TENANT.SETTINGS.MANAGE";

    public static final List<String> ALL_PERMISSIONS = List.of(
            PERM_OMS_READ,
            PERM_OMS_CREATE,
            PERM_OMS_SPLIT,
            PERM_IMS_ADJUST,
            PERM_WMS_WAVE,
            PERM_WMS_RF,
            PERM_TMS_DISPATCH,
            PERM_BILLING_APPROVE,
            PERM_WORKFLOW_MANAGE,
            PERM_USER_MANAGE,
            PERM_SETTINGS_MANAGE
    );

    // 11 Exact Module Entitlement Keys
    public static final String MOD_OMS = "OMS";
    public static final String MOD_IMS = "IMS";
    public static final String MOD_WMS = "WMS";
    public static final String MOD_TMS = "TMS";
    public static final String MOD_PROCUREMENT = "PROCUREMENT";
    public static final String MOD_PIM = "PIM";
    public static final String MOD_RETURNS = "RETURNS";
    public static final String MOD_BILLING_3PL = "BILLING_3PL";
    public static final String MOD_ANALYTICS = "ANALYTICS";
    public static final String MOD_AI_COPILOT = "AI_COPILOT";
    public static final String MOD_WORKFLOWS = "WORKFLOWS";

    public static final List<String> ALL_MODULES = List.of(
            MOD_OMS,
            MOD_IMS,
            MOD_WMS,
            MOD_TMS,
            MOD_PROCUREMENT,
            MOD_PIM,
            MOD_RETURNS,
            MOD_BILLING_3PL,
            MOD_ANALYTICS,
            MOD_AI_COPILOT,
            MOD_WORKFLOWS
    );

    public static final Map<String, List<String>> DEFAULT_RBAC_MATRIX = Map.of(
            ROLE_SUPER_ADMIN, ALL_PERMISSIONS,
            ROLE_TENANT_ADMIN, ALL_PERMISSIONS,
            ROLE_VP_SUPPLY_CHAIN, List.of(
                    PERM_OMS_READ, PERM_OMS_CREATE, PERM_OMS_SPLIT,
                    PERM_IMS_ADJUST, PERM_WMS_WAVE, PERM_TMS_DISPATCH,
                    PERM_BILLING_APPROVE, PERM_WORKFLOW_MANAGE
            ),
            ROLE_WAREHOUSE_MANAGER, List.of(
                    PERM_OMS_READ, PERM_WMS_WAVE, PERM_WMS_RF, PERM_TMS_DISPATCH
            ),
            ROLE_INVENTORY_CONTROLLER, List.of(
                    PERM_OMS_READ, PERM_IMS_ADJUST
            ),
            ROLE_FINANCE_RECONCILIATION, List.of(
                    PERM_OMS_READ, PERM_BILLING_APPROVE
            )
    );

    // Kafka Topics
    public static final String TOPIC_OMS_ORDERS = "nexus.oms.orders.v1";
    public static final String TOPIC_IMS_INVENTORY = "nexus.ims.inventory.v1";
    public static final String TOPIC_IMS_TRANSFERS = "nexus.ims.transfers.v1";
    public static final String TOPIC_WMS_WAREHOUSE = "nexus.wms.warehouse.v1";
    public static final String TOPIC_TMS_SHIPMENTS = "nexus.tms.shipments.v1";
    public static final String TOPIC_TMS_LOGISTICS = "nexus.tms.logistics.v1";
    public static final String TOPIC_PROCUREMENT_PO = "nexus.procurement.po.v1";
    public static final String TOPIC_PIM_SYNDICATION = "nexus.pim.syndication.v1";
    public static final String TOPIC_RETURNS_RMA = "nexus.returns.rma.v1";
    public static final String TOPIC_BILLING_FINANCE = "nexus.billing.finance.v1";
    public static final String TOPIC_WORKFLOW_AUTOMATION = "nexus.workflow.automation.v1";
    public static final String TOPIC_PLATFORM_GOVERNANCE = "nexus.platform.tenant.v1";

    /**
     * Neutralizes CSV formula injection characters (=, +, -, @, tab, CR) and RFC-4180 quotes values.
     */
    public static String csvCell(Object value) {
        String str = value == null ? "" : String.valueOf(value);
        if (!str.isEmpty()) {
            char first = str.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                str = "'" + str;
            }
        }
        return "\"" + str.replace("\"", "\"\"") + "\"";
    }
}
