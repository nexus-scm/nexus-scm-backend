package com.nexus.scm.modules;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public InventoryController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(@RequestParam(required = false) String warehouseId) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        if (warehouseId != null && !warehouseId.isBlank()) {
            guard.assertWarehouseScope(ctx, warehouseId);
            return ApiResponse.ok(jdbc.queryForList(
                    "SELECT id, sku, name, warehouse_id AS \"warehouseId\", batch, bin_location AS \"binLocation\", " +
                            "abc_class AS \"abcClass\", on_hand AS \"onHand\", reserved, available, reorder_point AS \"reorderPoint\", " +
                            "unit_cost AS \"unitCost\", expiry_date AS \"expiryDate\", channel_buffers AS \"channelBuffers\", status, version " +
                            "FROM inventory_balances WHERE tenant_id = ? AND warehouse_id = ? ORDER BY sku ASC",
                    ctx.tenantId(), warehouseId
            ));
        }
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, sku, name, warehouse_id AS \"warehouseId\", batch, bin_location AS \"binLocation\", " +
                        "abc_class AS \"abcClass\", on_hand AS \"onHand\", reserved, available, reorder_point AS \"reorderPoint\", " +
                        "unit_cost AS \"unitCost\", expiry_date AS \"expiryDate\", channel_buffers AS \"channelBuffers\", status, version " +
                        "FROM inventory_balances WHERE tenant_id = ? ORDER BY sku ASC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/adjustments")
    @Transactional
    public ApiResponse<Map<String, Object>> adjust(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String sku = JsonUtils.str(body, "sku", "");
        String whId = JsonUtils.str(body, "warehouseId", "");
        int qtyDelta = JsonUtils.intVal(body, "qtyDelta", 0);
        String reason = JsonUtils.str(body, "reason", "Manual adjustment");
        guard.assertWarehouseScope(ctx, whId);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM inventory_balances WHERE tenant_id = ? AND sku = ? AND warehouse_id = ? FOR UPDATE",
                ctx.tenantId(), sku, whId
        );
        if (rows.isEmpty()) throw new ApiException("NOT_FOUND", "Inventory SKU balance not found", HttpStatus.NOT_FOUND);
        Map<String, Object> inv = rows.get(0);
        int onHand = ((Number) inv.get("on_hand")).intValue();
        int reserved = ((Number) inv.get("reserved")).intValue();
        int nextOnHand = onHand + qtyDelta;
        int nextAvail = nextOnHand - reserved;

        if (nextOnHand < 0 || nextAvail < 0) {
            throw new ApiException(
                    "NEGATIVE_AVAILABLE_STOCK",
                    "Adjustment would result in negative on-hand or available stock (reserved=" + reserved + ")",
                    HttpStatus.CONFLICT
            );
        }

        int reorder = ((Number) inv.get("reorder_point")).intValue();
        String status = nextAvail == 0 ? "OUT_OF_STOCK" : nextAvail <= reorder ? "LOW_STOCK" : "IN_STOCK";
        jdbc.update(
                "UPDATE inventory_balances SET on_hand = ?, available = ?, status = ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                nextOnHand, nextAvail, status, inv.get("id")
        );
        jdbc.update(
                "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) " +
                        "VALUES (?, ?, ?, ?, 'ADJUSTMENT', ?, 'MANUAL', ?, ?, ?)",
                UUID.randomUUID().toString(), ctx.tenantId(), sku, whId, qtyDelta, sku, reason, ctx.email()
        );
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_IMS_INVENTORY, sku,
                "INVENTORY_ADJUSTED", "IMS", sku + " adjusted by " + qtyDelta + " at " + whId,
                Map.of("sku", sku, "warehouseId", whId, "onHand", nextOnHand, "available", nextAvail));

        return ApiResponse.ok(Map.of("sku", sku, "warehouseId", whId, "onHand", nextOnHand, "reserved", reserved, "available", nextAvail, "status", status));
    }

    @PostMapping("/transfers")
    @Transactional
    public ApiResponse<Map<String, Object>> transfer(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String sku = JsonUtils.str(body, "sku", "");
        String fromWh = JsonUtils.str(body, "fromWarehouseId", "");
        String toWh = JsonUtils.str(body, "toWarehouseId", "");
        int qty = JsonUtils.intVal(body, "qty", 0);
        if (qty <= 0 || fromWh.equals(toWh)) {
            throw new ApiException("VALIDATION_ERROR", "Positive qty and distinct warehouses required", HttpStatus.BAD_REQUEST);
        }
        guard.assertWarehouseScope(ctx, fromWh);

        List<Map<String, Object>> srcRows = jdbc.queryForList(
                "SELECT * FROM inventory_balances WHERE tenant_id = ? AND sku = ? AND warehouse_id = ? FOR UPDATE",
                ctx.tenantId(), sku, fromWh
        );
        if (srcRows.isEmpty()) throw new ApiException("NOT_FOUND", "Source inventory balance not found", HttpStatus.NOT_FOUND);
        Map<String, Object> src = srcRows.get(0);
        int srcAvail = ((Number) src.get("available")).intValue();
        if (srcAvail < qty) {
            throw new ApiException("NEGATIVE_AVAILABLE_STOCK", "Insufficient available stock at source warehouse", HttpStatus.CONFLICT);
        }

        String stoRef = "STO-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update(
                "UPDATE inventory_balances SET on_hand = on_hand - ?, available = available - ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                qty, qty, src.get("id")
        );
        jdbc.update(
                "INSERT INTO inventory_balances (id, tenant_id, sku, name, warehouse_id, bin_location, abc_class, on_hand, reserved, available, reorder_point, unit_cost, status) " +
                        "VALUES (?, ?, ?, ?, ?, 'RECEIVING-01', ?, ?, 0, ?, ?, ?, 'IN_STOCK') " +
                        "ON CONFLICT (tenant_id, sku, warehouse_id) DO UPDATE SET on_hand = inventory_balances.on_hand + EXCLUDED.on_hand, available = inventory_balances.available + EXCLUDED.available, version = inventory_balances.version + 1, updated_at = NOW()",
                UUID.randomUUID().toString(), ctx.tenantId(), sku, src.get("name"), toWh, src.get("abc_class"), qty, qty, src.get("reorder_point"), src.get("unit_cost")
        );
        jdbc.update(
                "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) VALUES (?, ?, ?, ?, 'STO_OUT', ?, 'TRANSFER', ?, 'Inter-DC transfer out', ?)",
                UUID.randomUUID().toString(), ctx.tenantId(), sku, fromWh, -qty, stoRef, ctx.email()
        );
        jdbc.update(
                "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) VALUES (?, ?, ?, ?, 'STO_IN', ?, 'TRANSFER', ?, 'Inter-DC transfer in', ?)",
                UUID.randomUUID().toString(), ctx.tenantId(), sku, toWh, qty, stoRef, ctx.email()
        );

        int resolved = jdbc.update(
                "UPDATE sales_orders o SET status = 'NEW', exception_reason = NULL, updated_at = NOW() " +
                        "WHERE o.tenant_id = ? AND o.warehouse_id = ? AND o.status = 'EXCEPTION' " +
                        "AND EXISTS (SELECT 1 FROM sales_order_lines l WHERE l.order_id = o.id AND l.sku = ?)",
                ctx.tenantId(), toWh, sku
        );

        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_IMS_TRANSFERS, stoRef,
                "STO_COMPLETED", "IMS", "Transferred " + qty + "x " + sku + " from " + fromWh + " to " + toWh,
                Map.of("stoRef", stoRef, "sku", sku, "qty", qty, "fromWarehouseId", fromWh, "toWarehouseId", toWh, "resolvedExceptions", resolved));

        return ApiResponse.ok(Map.of("stoRef", stoRef, "sku", sku, "qty", qty, "resolvedExceptions", resolved));
    }

    @PutMapping("/{id}/channel-buffers")
    @Transactional
    public ApiResponse<Map<String, Object>> updateBuffers(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String json = JsonUtils.toJson(body.getOrDefault("channelBuffers", body));
        int updated = jdbc.update(
                "UPDATE inventory_balances SET channel_buffers = ?::jsonb, version = version + 1, updated_at = NOW() WHERE tenant_id = ? AND id = ?",
                json, ctx.tenantId(), id
        );
        if (updated == 0) throw new ApiException("NOT_FOUND", "Inventory row not found", HttpStatus.NOT_FOUND);
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_IMS_INVENTORY, id,
                "CHANNEL_ATP_SYNC", "IMS", "Updated channel safety buffers for " + id, body);
        return ApiResponse.ok(Map.of("id", id, "updated", true));
    }

    @GetMapping("/movements")
    public ApiResponse<List<Map<String, Object>>> movements(@RequestParam(required = false) String sku) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        if (sku != null && !sku.isBlank()) {
            return ApiResponse.ok(jdbc.queryForList(
                    "SELECT id, sku, warehouse_id AS \"warehouseId\", movement_type AS \"movementType\", qty_delta AS \"qtyDelta\", " +
                            "reference_type AS \"referenceType\", reference_id AS \"referenceId\", reason, actor_email AS \"actorEmail\", created_at AS \"createdAt\" " +
                            "FROM stock_movements WHERE tenant_id = ? AND sku = ? ORDER BY created_at DESC LIMIT 200",
                    ctx.tenantId(), sku
            ));
        }
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, sku, warehouse_id AS \"warehouseId\", movement_type AS \"movementType\", qty_delta AS \"qtyDelta\", " +
                        "reference_type AS \"referenceType\", reference_id AS \"referenceId\", reason, actor_email AS \"actorEmail\", created_at AS \"createdAt\" " +
                        "FROM stock_movements WHERE tenant_id = ? ORDER BY created_at DESC LIMIT 200",
                ctx.tenantId()
        ));
    }

    @PostMapping("/bulk-import")
    @Transactional
    public ApiResponse<Map<String, Object>> bulkImport(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        List<Map<String, Object>> items = JsonUtils.readMapList(body.get("items"));
        int upserted = 0;
        for (Map<String, Object> item : items) {
            int qty = Math.max(0, JsonUtils.intVal(item, "onHand", 0));
            jdbc.update(
                    "INSERT INTO inventory_balances (id, tenant_id, sku, name, warehouse_id, bin_location, on_hand, reserved, available, reorder_point, unit_cost, status) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, 'IN_STOCK') " +
                            "ON CONFLICT (tenant_id, sku, warehouse_id) DO UPDATE SET on_hand = EXCLUDED.on_hand, available = GREATEST(EXCLUDED.on_hand - inventory_balances.reserved, 0), updated_at = NOW()",
                    UUID.randomUUID().toString(), ctx.tenantId(),
                    JsonUtils.str(item, "sku", ""), JsonUtils.str(item, "name", ""),
                    JsonUtils.str(item, "warehouseId", ""), JsonUtils.str(item, "binLocation", "A-01-01"),
                    qty, qty, JsonUtils.intVal(item, "reorderPoint", 20), JsonUtils.doubleVal(item, "unitCost", 10.0)
            );
            upserted++;
        }
        return ApiResponse.ok(Map.of("upserted", upserted));
    }

    @GetMapping("/lots")
    public ApiResponse<List<Map<String, Object>>> listLots() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, lot_number AS \"lotNumber\", sku, product_name AS \"productName\", warehouse_id AS \"warehouseId\", " +
                        "bin_location AS \"binLocation\", mfg_date AS \"mfgDate\", expiry_date AS \"expiryDate\", qty_on_hand AS \"qtyOnHand\", " +
                        "serial_tracking AS \"serialTracking\", serials, status FROM lot_batches WHERE tenant_id = ? ORDER BY expiry_date ASC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/lots")
    @Transactional
    public ApiResponse<Map<String, Object>> createLot(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String id = UUID.randomUUID().toString();
        jdbc.update(
                "INSERT INTO lot_batches (id, tenant_id, lot_number, sku, product_name, warehouse_id, bin_location, mfg_date, expiry_date, qty_on_hand, serial_tracking, serials, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'ACTIVE')",
                id, ctx.tenantId(), JsonUtils.str(body, "lotNumber", "LOT-" + id.substring(0, 6)),
                JsonUtils.str(body, "sku", ""), JsonUtils.str(body, "productName", ""),
                JsonUtils.str(body, "warehouseId", ""), JsonUtils.str(body, "binLocation", "A-01"),
                JsonUtils.str(body, "mfgDate", "2026-01-01"), JsonUtils.str(body, "expiryDate", "2027-01-01"),
                JsonUtils.intVal(body, "qtyOnHand", 0), JsonUtils.boolVal(body, "serialTracking", false),
                JsonUtils.toJson(body.getOrDefault("serials", List.of()))
        );
        return ApiResponse.ok(Map.of("id", id, "status", "ACTIVE"));
    }

    @PatchMapping("/lots/{id}/quarantine")
    @Transactional
    public ApiResponse<Map<String, Object>> quarantineLot(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String status = body != null && "ACTIVE".equalsIgnoreCase(JsonUtils.str(body, "status", "")) ? "ACTIVE" : "QUARANTINED";
        jdbc.update("UPDATE lot_batches SET status = ? WHERE tenant_id = ? AND id = ?", status, ctx.tenantId(), id);
        return ApiResponse.ok(Map.of("id", id, "status", status));
    }

    @GetMapping("/bundles")
    public ApiResponse<List<Map<String, Object>>> listBundles() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        List<Map<String, Object>> bundles = jdbc.queryForList(
                "SELECT id, kit_sku AS \"kitSku\", name, channel_price AS \"channelPrice\", warehouse_id AS \"warehouseId\", components, status FROM product_bundles WHERE tenant_id = ?",
                ctx.tenantId()
        );
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> b : bundles) {
            List<Map<String, Object>> comps = JsonUtils.readMapList(b.get("components"));
            int buildable = Integer.MAX_VALUE;
            for (Map<String, Object> c : comps) {
                String cSku = JsonUtils.str(c, "sku", "");
                int cQty = Math.max(1, JsonUtils.intVal(c, "qty", 1));
                Integer avail = jdbc.queryForObject(
                        "SELECT COALESCE(SUM(available), 0) FROM inventory_balances WHERE tenant_id = ? AND sku = ? AND warehouse_id = ?",
                        Integer.class, ctx.tenantId(), cSku, b.get("warehouseId")
                );
                buildable = Math.min(buildable, (avail == null ? 0 : avail) / cQty);
            }
            Map<String, Object> m = new LinkedHashMap<>(b);
            m.put("components", comps);
            m.put("buildableQty", buildable == Integer.MAX_VALUE ? 0 : buildable);
            out.add(m);
        }
        return ApiResponse.ok(out);
    }

    @PostMapping("/bundles")
    @Transactional
    public ApiResponse<Map<String, Object>> createBundle(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String id = UUID.randomUUID().toString();
        jdbc.update(
                "INSERT INTO product_bundles (id, tenant_id, kit_sku, name, channel_price, warehouse_id, components, status) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, 'ACTIVE')",
                id, ctx.tenantId(), JsonUtils.str(body, "kitSku", ""), JsonUtils.str(body, "name", ""),
                JsonUtils.doubleVal(body, "channelPrice", 0), JsonUtils.str(body, "warehouseId", ""),
                JsonUtils.toJson(body.getOrDefault("components", List.of()))
        );
        return ApiResponse.ok(Map.of("id", id, "status", "ACTIVE"));
    }

    @GetMapping("/cycle-counts")
    public ApiResponse<List<Map<String, Object>>> listCycleCounts() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        boolean canApprove = ctx.permissions().contains(SecurityConstants.PERM_IMS_ADJUST)
                && (SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())
                || SecurityConstants.ROLE_TENANT_ADMIN.equals(ctx.role())
                || SecurityConstants.ROLE_INVENTORY_CONTROLLER.equals(ctx.role())
                || SecurityConstants.ROLE_VP_SUPPLY_CHAIN.equals(ctx.role()));

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, task_number AS \"taskNumber\", warehouse_id AS \"warehouseId\", bin_location AS \"binLocation\", " +
                        "sku, system_qty AS \"systemQty\", counted_qty AS \"countedQty\", assigned_to AS \"assignedTo\", status " +
                        "FROM cycle_count_tasks WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        );
        return ApiResponse.ok(rows.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            if ("PENDING".equals(r.get("status")) && !canApprove) {
                m.put("systemQty", null);
            }
            return m;
        }).toList());
    }

    @PostMapping("/cycle-counts")
    @Transactional
    public ApiResponse<Map<String, Object>> createCycleCount(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        String id = UUID.randomUUID().toString();
        String taskNum = "CC-" + (1000 + new Random().nextInt(9000));
        String sku = JsonUtils.str(body, "sku", "");
        String whId = JsonUtils.str(body, "warehouseId", "");
        Integer sysQty = jdbc.queryForObject(
                "SELECT COALESCE(on_hand, 0) FROM inventory_balances WHERE tenant_id = ? AND sku = ? AND warehouse_id = ? LIMIT 1",
                Integer.class, ctx.tenantId(), sku, whId
        );
        jdbc.update(
                "INSERT INTO cycle_count_tasks (id, tenant_id, task_number, warehouse_id, bin_location, sku, system_qty, assigned_to, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')",
                id, ctx.tenantId(), taskNum, whId, JsonUtils.str(body, "binLocation", "A-01-01"),
                sku, sysQty == null ? 0 : sysQty, JsonUtils.str(body, "assignedTo", ctx.email())
        );
        return ApiResponse.ok(Map.of("id", id, "taskNumber", taskNum, "status", "PENDING"));
    }

    @PostMapping("/cycle-counts/{id}/submit")
    @Transactional
    public ApiResponse<Map<String, Object>> submitCycleCount(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_IMS);
        int counted = Math.max(0, JsonUtils.intVal(body, "countedQty", 0));
        Map<String, Object> task = jdbc.queryForMap("SELECT * FROM cycle_count_tasks WHERE tenant_id = ? AND id = ?", ctx.tenantId(), id);
        int sys = ((Number) task.get("system_qty")).intValue();
        String nextStatus = counted == sys ? "APPROVED" : "VARIANCE";
        jdbc.update("UPDATE cycle_count_tasks SET counted_qty = ?, status = ? WHERE id = ?", counted, nextStatus, id);
        return ApiResponse.ok(Map.of("id", id, "countedQty", counted, "status", nextStatus));
    }

    @PostMapping("/cycle-counts/{id}/approve")
    @Transactional
    public ApiResponse<Map<String, Object>> approveCycleCount(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_IMS, SecurityConstants.PERM_IMS_ADJUST);
        Map<String, Object> task = jdbc.queryForMap("SELECT * FROM cycle_count_tasks WHERE tenant_id = ? AND id = ?", ctx.tenantId(), id);
        if (task.get("counted_qty") == null) {
            throw new ApiException("VALIDATION_ERROR", "Cycle count has not been submitted yet", HttpStatus.BAD_REQUEST);
        }
        int counted = ((Number) task.get("counted_qty")).intValue();
        int sys = ((Number) task.get("system_qty")).intValue();
        int delta = counted - sys;
        jdbc.update("UPDATE cycle_count_tasks SET status = 'APPROVED' WHERE id = ?", id);
        if (delta != 0) {
            adjust(Map.of(
                    "sku", task.get("sku"),
                    "warehouseId", task.get("warehouse_id"),
                    "qtyDelta", delta,
                    "reason", "Approved cycle count " + task.get("task_number")
            ));
        }
        return ApiResponse.ok(Map.of("id", id, "status", "APPROVED", "deltaApplied", delta));
    }

    @PostMapping("/draft-reorder-po")
    @Transactional
    public ApiResponse<Map<String, Object>> draftReorderPo(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PROCUREMENT);
        String id = "po-" + UUID.randomUUID().toString().substring(0, 8);
        String poNum = "PO-" + (10000 + new Random().nextInt(90000));
        int qty = Math.max(1, JsonUtils.intVal(body, "qty", 100));
        double total = qty * JsonUtils.doubleVal(body, "unitCost", 25.0);
        jdbc.update(
                "INSERT INTO purchase_orders (id, tenant_id, po_number, supplier, warehouse_id, sku, qty, items_count, total_amount, expected_date, match_status, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, '2026-12-31', 'PENDING', 'DRAFT')",
                id, ctx.tenantId(), poNum, JsonUtils.str(body, "supplier", "Global Supply Corp"),
                JsonUtils.str(body, "warehouseId", ""), JsonUtils.str(body, "sku", ""), qty, total
        );
        return ApiResponse.ok(Map.of("id", id, "poNumber", poNum, "status", "DRAFT", "totalAmount", total));
    }
}
