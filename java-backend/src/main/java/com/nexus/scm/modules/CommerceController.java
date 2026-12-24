package com.nexus.scm.modules;

import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class CommerceController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public CommerceController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    // ============ PIM / CATALOG ============

    @GetMapping({"/catalog/products", "/products"})
    public ApiResponse<List<Map<String, Object>>> listProducts() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PIM);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, sku, name, category, brand, unit_price AS \"unitPrice\", completeness_pct AS \"completenessPct\", " +
                        "channels, last_synced AS \"lastSynced\", status FROM products WHERE tenant_id = ? ORDER BY sku ASC",
                ctx.tenantId()
        ));
    }

    @PostMapping({"/catalog/products", "/products"})
    @Transactional
    public ApiResponse<Map<String, Object>> upsertProduct(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PIM);
        String id = UUID.randomUUID().toString();
        String sku = JsonUtils.str(body, "sku", "");
        jdbc.update(
                "INSERT INTO products (id, tenant_id, sku, name, category, brand, unit_price, completeness_pct, channels, last_synced, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, NOW(), 'PUBLISHED') " +
                        "ON CONFLICT (tenant_id, sku) DO UPDATE SET name = EXCLUDED.name, unit_price = EXCLUDED.unit_price, channels = EXCLUDED.channels, last_synced = NOW()",
                id, ctx.tenantId(), sku, JsonUtils.str(body, "name", sku),
                JsonUtils.str(body, "category", "General"), JsonUtils.str(body, "brand", "Nexus"),
                JsonUtils.doubleVal(body, "unitPrice", 0), JsonUtils.intVal(body, "completenessPct", 90),
                JsonUtils.toJson(body.getOrDefault("channels", List.of("Shopify", "Amazon")))
        );
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_PIM_SYNDICATION, sku,
                "PRODUCT_SYNDICATED", "PIM", "Syndicated SKU " + sku, Map.of("sku", sku));
        return ApiResponse.ok(Map.of("sku", sku, "status", "PUBLISHED"));
    }

    // ============ CUSTOMERS ============

    @GetMapping("/customers")
    public ApiResponse<List<Map<String, Object>>> listCustomers() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_OMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, code, name, segment, tier, orders_ytd AS \"ordersYtd\", credit_limit AS \"creditLimit\", " +
                        "credit_used AS \"creditUsed\", status FROM customers WHERE tenant_id = ? ORDER BY name ASC",
                ctx.tenantId()
        ));
    }

    // ============ STORE OPS (BOPIS / SFS) ============

    @GetMapping("/store-ops/tasks")
    public ApiResponse<List<Map<String, Object>>> listStoreTasks() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_OMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, ticket, order_number AS \"orderNumber\", store, customer, type, items, sla_remaining AS \"slaRemaining\", status " +
                        "FROM store_ops_tasks WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PatchMapping("/store-ops/tasks/{id}/status")
    @Transactional
    public ApiResponse<Map<String, Object>> updateStoreTask(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_OMS);
        String status = JsonUtils.str(body, "status", "READY_FOR_PICKUP").toUpperCase();
        jdbc.update("UPDATE store_ops_tasks SET status = ? WHERE tenant_id = ? AND id = ?", status, ctx.tenantId(), id);
        return ApiResponse.ok(Map.of("id", id, "status", status));
    }

    // ============ RETURNS / RMA ============

    @GetMapping("/returns")
    public ApiResponse<List<Map<String, Object>>> listReturns() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_RETURNS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, rma_number AS \"rmaNumber\", order_number AS \"orderNumber\", sku, warehouse_id AS \"warehouseId\", " +
                        "reason, qty, refund_amount AS \"refundAmount\", qc_status AS \"qcStatus\", status, source_shipment_id AS \"sourceShipmentId\" " +
                        "FROM returns WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/returns/{id}/qc")
    @Transactional
    public ApiResponse<Map<String, Object>> processRmaQc(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_RETURNS);
        String qc = JsonUtils.str(body, "qcStatus", "RESTOCK").toUpperCase();
        Map<String, Object> rma = jdbc.queryForMap("SELECT * FROM returns WHERE tenant_id = ? AND (id = ? OR rma_number = ?)", ctx.tenantId(), id, id);
        String nextStatus = "RESTOCK".equals(qc) || "PASS".equals(qc) ? "RESTOCKED" : "SCRAPPED";
        jdbc.update("UPDATE returns SET qc_status = ?, status = ? WHERE id = ?", qc, nextStatus, rma.get("id"));

        if ("RESTOCKED".equals(nextStatus)) {
            int qty = ((Number) rma.get("qty")).intValue();
            String sku = String.valueOf(rma.get("sku"));
            String whId = String.valueOf(rma.get("warehouse_id"));
            jdbc.update(
                    "UPDATE inventory_balances SET on_hand = on_hand + ?, available = available + ?, version = version + 1, updated_at = NOW() " +
                            "WHERE tenant_id = ? AND sku = ? AND warehouse_id = ?",
                    qty, qty, ctx.tenantId(), sku, whId
            );
            jdbc.update(
                    "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) " +
                            "VALUES (?, ?, ?, ?, 'RMA_RESTOCK', ?, 'RMA', ?, 'RMA QC passed & restocked', ?)",
                    UUID.randomUUID().toString(), ctx.tenantId(), sku, whId, qty, rma.get("rma_number"), ctx.email()
            );
        }
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_RETURNS_RMA, String.valueOf(rma.get("rma_number")),
                "RMA_QC_COMPLETED", "RETURNS", "RMA " + rma.get("rma_number") + " -> " + nextStatus,
                Map.of("rmaId", rma.get("id"), "qcStatus", qc, "status", nextStatus));
        return ApiResponse.ok(Map.of("id", rma.get("id"), "qcStatus", qc, "status", nextStatus));
    }
}
