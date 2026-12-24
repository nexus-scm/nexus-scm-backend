package com.nexus.scm.db;

import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.security.JwtService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class SeedRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final boolean seedEnabled;

    public SeedRunner(
            JdbcTemplate jdbc,
            PasswordEncoder passwordEncoder,
            @Value("${app.seed.enabled:true}") boolean seedEnabled
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.seedEnabled = seedEnabled;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!seedEnabled) {
            log.info("SeedRunner disabled (app.seed.enabled=false)");
            return;
        }
        String allMods = JsonUtils.toJson(SecurityConstants.ALL_MODULES);
        String starterMods = JsonUtils.toJson(List.of("OMS", "IMS", "WMS", "ANALYTICS"));

        // 1. Seed 4 Tenants
        upsertTenant("ten-acme", "ACME", "Acme Retail Group", "Acme SCM Cloud", "#2563EB", "Enterprise", "US-EAST", 12, 100, 48200, 250000, 12500, allMods, "ACTIVE");
        upsertTenant("ten-apex", "APEX", "Apex Logistics 3PL", "Apex Control Tower", "#0EA5E9", "Enterprise", "AP-SOUTH", 8, 75, 31500, 150000, 9800, allMods, "ACTIVE");
        upsertTenant("ten-nova", "NOVA", "Nova Commerce Ltd", "Nova Fulfillment", "#10B981", "Growth", "EU-WEST", 5, 25, 11200, 50000, 4200, starterMods, "ACTIVE");
        upsertTenant("ten-volt", "VOLT", "Volt Electronics", "Volt SCM", "#F59E0B", "Starter", "US-WEST", 2, 10, 1800, 10000, 1500, starterMods, "SUSPENDED");

        // 2. Default RBAC Matrix for all tenants
        for (String tid : List.of("ten-acme", "ten-apex", "ten-nova", "ten-volt")) {
            for (var entry : SecurityConstants.DEFAULT_RBAC_MATRIX.entrySet()) {
                jdbc.update(
                        "INSERT INTO rbac_policies (id, tenant_id, role, permissions) VALUES (?, ?, ?, ?::jsonb) " +
                                "ON CONFLICT (tenant_id, role) DO NOTHING",
                        UUID.randomUUID().toString(), tid, entry.getKey(), JsonUtils.toJson(entry.getValue())
                );
            }
        }

        // 3. Seed 5 Users (demo password: password123)
        String demoHash = passwordEncoder.encode("password123");
        upsertUser("usr-superadmin", "ten-acme", "Elena Vance", "superadmin@nexus.io", demoHash, SecurityConstants.ROLE_SUPER_ADMIN, null);
        upsertUser("usr-admin", "ten-acme", "Marcus Chen", "admin@acme.io", demoHash, SecurityConstants.ROLE_TENANT_ADMIN, null);
        upsertUser("usr-vp", "ten-acme", "Priya Nair", "vp@acme.io", demoHash, SecurityConstants.ROLE_VP_SUPPLY_CHAIN, null);
        upsertUser("usr-whm", "ten-acme", "Diego Silva", "whm@acme.io", demoHash, SecurityConstants.ROLE_WAREHOUSE_MANAGER, "wh-east-01");
        upsertUser("usr-inv", "ten-acme", "Aisha Patel", "inv@acme.io", demoHash, SecurityConstants.ROLE_INVENTORY_CONTROLLER, null);

        // 4. Warehouses
        upsertWarehouse("wh-east-01", "ten-acme", "NJ-DC1", "Newark Mega Hub", "US-EAST", 74, 3, 2, 220, 24, 14);
        upsertWarehouse("wh-west-01", "ten-acme", "LA-DC2", "Los Angeles Fulfillment", "US-WEST", 62, 2, 1, 195, 18, 10);
        upsertWarehouse("wh-eu-01", "ten-acme", "RTM-DC3", "Rotterdam Gateway", "EU-WEST", 55, 1, 1, 175, 16, 8);
        upsertWarehouse("wh-ap-01", "ten-acme", "BLR-DC4", "Bengaluru Smart DC", "AP-SOUTH", 68, 2, 1, 210, 20, 12);

        // 5. Inventory balances & lots
        upsertInventory("inv-1", "ten-acme", "SKU-1001", "AeroRun Sneaker 42", "wh-east-01", "A-01-01", "A", 420, 40, 380, 60, 48.0);
        upsertInventory("inv-2", "ten-acme", "SKU-1002", "SmartWatch Pro S4", "wh-east-01", "B-02-04", "A", 150, 25, 125, 40, 120.0);
        upsertInventory("inv-3", "ten-acme", "SKU-1003", "NoiseCancel Buds", "wh-west-01", "C-03-02", "B", 35, 10, 25, 40, 35.0);

        jdbc.update(
                "INSERT INTO lot_batches (id, tenant_id, lot_number, sku, product_name, warehouse_id, bin_location, mfg_date, expiry_date, qty_on_hand, serial_tracking, serials, status) " +
                        "VALUES ('lot-1', 'ten-acme', 'LOT-2026-A1', 'SKU-1002', 'SmartWatch Pro S4', 'wh-east-01', 'B-02-04', '2026-01-10', '2027-06-30', 150, TRUE, '[\"SN-001\",\"SN-002\"]'::jsonb, 'ACTIVE') " +
                        "ON CONFLICT (id) DO NOTHING"
        );

        // 6. Virtual bundle & Cycle count
        jdbc.update(
                "INSERT INTO product_bundles (id, tenant_id, kit_sku, name, channel_price, warehouse_id, components, status) " +
                        "VALUES ('bnd-1', 'ten-acme', 'KIT-FITNESS', 'Ultimate Fitness Pack', 229.0, 'wh-east-01', '[{\"sku\":\"SKU-1001\",\"qty\":1},{\"sku\":\"SKU-1002\",\"qty\":1}]'::jsonb, 'ACTIVE') " +
                        "ON CONFLICT (tenant_id, kit_sku) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO cycle_count_tasks (id, tenant_id, task_number, warehouse_id, bin_location, sku, system_qty, assigned_to, status) " +
                        "VALUES ('cc-1', 'ten-acme', 'CC-2026-01', 'wh-east-01', 'A-01-01', 'SKU-1001', 420, 'inv@acme.io', 'PENDING') " +
                        "ON CONFLICT (id) DO NOTHING"
        );

        // 7. Sample Sales Orders
        OffsetDateTime due = Instant.now().plusSeconds(86400).atOffset(ZoneOffset.UTC);
        upsertOrder("ord-1001", "ten-acme", "ORD-10001", "Shopify", "Maya Lin", "wh-east-01", 2, 240.0, due, "EXPRESS", "ALLOCATED");
        upsertOrder("ord-1002", "ten-acme", "ORD-10002", "Amazon", "Liam Brooks", "wh-west-01", 1, 129.0, due, "STANDARD", "EXCEPTION");
        upsertOrder("ord-1003", "ten-acme", "ORD-10003", "B2B EDI", "Nordic Outfitters", "wh-east-01", 50, 56000.0, due, "SAME_DAY", "NEW");

        // 8. Carrier Rate Cards & NDR Shipment
        jdbc.update(
                "INSERT INTO carrier_rate_cards (id, tenant_id, carrier, service, base_rate, per_kg_rate, eta_days, reliability_pct, zones) " +
                        "VALUES ('rate-1', 'ten-acme', 'BlueDart', 'EXPRESS', 6.5, 2.2, 2, 98.7, '[\"US-EAST\",\"US-WEST\"]'::jsonb) ON CONFLICT (id) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO shipments (id, tenant_id, awb, order_number, carrier, service, manifest, destination, eta, cost, weight_kg, attempts, ndr_reason, status) " +
                        "VALUES ('shp-1', 'ten-acme', 'AWB-NDR-9001', 'ORD-10001', 'BlueDart', 'EXPRESS', 'MAN-101', 'New York, NY', '1d', 11.5, 2.0, 2, 'Customer unavailable', 'NDR') " +
                        "ON CONFLICT (tenant_id, awb) DO NOTHING"
        );

        // 9. Supplier, PO, Product, Customer, Settlement, 3PL Bill
        jdbc.update(
                "INSERT INTO suppliers (id, tenant_id, code, name, category, lead_time_days, on_time_pct, quality_score, active_pos, payment_terms, status) " +
                        "VALUES ('sup-1', 'ten-acme', 'SUP-ALPHA', 'Alpha Footwear Mfg', 'Apparel', 10, 97.4, 98.2, 2, 'NET30', 'ACTIVE') " +
                        "ON CONFLICT (tenant_id, code) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO purchase_orders (id, tenant_id, po_number, supplier, warehouse_id, sku, qty, items_count, total_amount, expected_date, match_status, status) " +
                        "VALUES ('po-1', 'ten-acme', 'PO-8001', 'Alpha Footwear Mfg', 'wh-east-01', 'SKU-1001', 500, 1, 24000.0, '2026-12-30', 'PENDING', 'APPROVED') " +
                        "ON CONFLICT (tenant_id, po_number) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO products (id, tenant_id, sku, name, category, brand, unit_price, completeness_pct, channels, last_synced, status) " +
                        "VALUES ('prod-1', 'ten-acme', 'SKU-1001', 'AeroRun Sneaker 42', 'Footwear', 'Aero', 120.0, 96, '[\"Shopify\",\"Amazon\"]'::jsonb, NOW(), 'PUBLISHED') " +
                        "ON CONFLICT (tenant_id, sku) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO customers (id, tenant_id, code, name, segment, tier, orders_ytd, credit_limit, credit_used, status) " +
                        "VALUES ('cust-1', 'ten-acme', 'CUST-001', 'Nordic Outfitters', 'B2B Wholesale', 'PLATINUM', 42, 250000, 68000, 'ACTIVE') " +
                        "ON CONFLICT (tenant_id, code) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO settlements (id, tenant_id, ref, channel, period, gross_amount, fees, net_payout, variance, status) " +
                        "VALUES ('set-1', 'ten-acme', 'SET-2026-11', 'Amazon', 'Nov 2026', 84500, 6320, 78180, 0, 'PENDING') ON CONFLICT (id) DO NOTHING"
        );
        jdbc.update(
                "INSERT INTO three_pl_bills (id, tenant_id, client, warehouse_id, pallets, orders_picked, storage_fee, pick_pack_fee, vas_fee, total, status) " +
                        "VALUES ('3pl-1', 'ten-acme', 'Nova Commerce Ltd', 'wh-east-01', 42, 1850, 1680, 2775, 420, 4875, 'PENDING') ON CONFLICT (id) DO NOTHING"
        );

        // 10. Sample API Key (raw prefix only displayed; SHA-256 stored)
        String seedKeyHash = JwtService.sha256Hex("nxs_live_demo_seed_key_acme_2026");
        jdbc.update(
                "INSERT INTO api_keys (id, tenant_id, name, key_prefix, key_hash, scopes, revoked) " +
                        "VALUES ('key-demo', 'ten-acme', 'Demo ERP Key', 'nxs_live_demo_se', ?, ?::jsonb, FALSE) ON CONFLICT (key_hash) DO NOTHING",
                seedKeyHash, JsonUtils.toJson(SecurityConstants.ALL_PERMISSIONS)
        );

        log.info("Nexus SCM Java seed completed idempotently.");
    }

    private void upsertTenant(String id, String code, String name, String portal, String color, String plan,
                              String region, int activeUsers, int seatLimit, int monthlyOrders, int orderQuota,
                              double mrr, String modulesJson, String status) {
        jdbc.update(
                "INSERT INTO tenants (id, code, name, portal_name, accent_color, plan, region, active_users, seat_limit, monthly_orders, order_quota, mrr, enabled_modules, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT (code) DO NOTHING",
                id, code, name, portal, color, plan, region, activeUsers, seatLimit, monthlyOrders, orderQuota, mrr, modulesJson, status
        );
    }

    private void upsertUser(String id, String tenantId, String name, String email, String hash, String role, String scope) {
        jdbc.update(
                "INSERT INTO tenant_users (id, tenant_id, full_name, email, password_hash, role, warehouse_scope, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE') ON CONFLICT (email) DO NOTHING",
                id, tenantId, name, email, hash, role, scope
        );
    }

    private void upsertWarehouse(String id, String tenantId, String code, String name, String region,
                                 int util, int waves, int grns, int rate, int doorsTotal, int doorsActive) {
        jdbc.update(
                "INSERT INTO warehouses (id, tenant_id, code, name, region, utilization_pct, active_waves, open_grns, pick_rate_per_hr, dock_doors_total, dock_doors_active, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE') ON CONFLICT (tenant_id, code) DO NOTHING",
                id, tenantId, code, name, region, util, waves, grns, rate, doorsTotal, doorsActive
        );
    }

    private void upsertInventory(String id, String tenantId, String sku, String name, String whId, String bin,
                                 String abc, int onHand, int reserved, int avail, int reorder, double cost) {
        jdbc.update(
                "INSERT INTO inventory_balances (id, tenant_id, sku, name, warehouse_id, bin_location, abc_class, on_hand, reserved, available, reorder_point, unit_cost, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'IN_STOCK') ON CONFLICT (tenant_id, sku, warehouse_id) DO NOTHING",
                id, tenantId, sku, name, whId, bin, abc, onHand, reserved, avail, reorder, cost
        );
    }

    private void upsertOrder(String id, String tenantId, String orderNum, String channel, String customer,
                             String whId, int items, double total, OffsetDateTime due, String priority, String status) {
        jdbc.update(
                "INSERT INTO sales_orders (id, tenant_id, order_number, channel, customer, warehouse_id, items_count, total_amount, sla_deadline, sla_due_at, priority, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (tenant_id, order_number) DO NOTHING",
                id, tenantId, orderNum, channel, customer, whId, items, total, due.toString(), due, priority, status
        );
        jdbc.update(
                "INSERT INTO sales_order_lines (id, tenant_id, order_id, sku, name, qty, allocated, price) " +
                        "VALUES (?, ?, ?, 'SKU-1001', 'AeroRun Sneaker 42', ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                id + "-l1", tenantId, id, items, "ALLOCATED".equals(status) ? items : 0, items == 0 ? 0 : total / items
        );
    }
}
