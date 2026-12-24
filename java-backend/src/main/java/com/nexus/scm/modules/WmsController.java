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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class WmsController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public WmsController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    @GetMapping("/warehouses")
    public ApiResponse<List<Map<String, Object>>> listWarehouses() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, code, name, region, utilization_pct AS \"utilizationPct\", active_waves AS \"activeWaves\", " +
                        "open_grns AS \"openGrns\", pick_rate_per_hr AS \"pickRatePerHr\", dock_doors_total AS \"dockDoorsTotal\", " +
                        "dock_doors_active AS \"dockDoorsActive\", status FROM warehouses WHERE tenant_id = ? ORDER BY code ASC",
                ctx.tenantId()
        ));
    }

    @GetMapping({"/wms/bins", "/warehouses/{whId}/bins"})
    public ApiResponse<List<Map<String, Object>>> listBins(@PathVariable(required = false) String whId) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WMS);
        if (whId != null && !whId.isBlank()) {
            guard.assertWarehouseScope(ctx, whId);
            return ApiResponse.ok(jdbc.queryForList(
                    "SELECT id, warehouse_id AS \"warehouseId\", zone, aisle, bin, type, capacity_pct AS \"capacityPct\", sku_assigned AS \"skuAssigned\" " +
                            "FROM bin_locations WHERE tenant_id = ? AND warehouse_id = ? ORDER BY zone, aisle, bin",
                    ctx.tenantId(), whId
            ));
        }
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, warehouse_id AS \"warehouseId\", zone, aisle, bin, type, capacity_pct AS \"capacityPct\", sku_assigned AS \"skuAssigned\" " +
                        "FROM bin_locations WHERE tenant_id = ? ORDER BY warehouse_id, zone, aisle, bin",
                ctx.tenantId()
        ));
    }

    @GetMapping({"/wms/grns", "/warehouses/grns"})
    public ApiResponse<List<Map<String, Object>>> listGrns() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, grn_number AS \"grnNumber\", po_number AS \"poNumber\", supplier, warehouse_id AS \"warehouseId\", " +
                        "sku, received_qty AS \"receivedQty\", expected_qty AS \"expectedQty\", dock, putaway_bin AS \"putawayBin\", status " +
                        "FROM inbound_grns WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping({"/wms/grns", "/warehouses/grns"})
    @Transactional
    public ApiResponse<Map<String, Object>> createGrn(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_WAVE);
        String whId = JsonUtils.str(body, "warehouseId", "");
        guard.assertWarehouseScope(ctx, whId);
        String id = UUID.randomUUID().toString();
        String grnNum = "GRN-" + (10000 + new Random().nextInt(90000));
        int received = Math.max(0, JsonUtils.intVal(body, "receivedQty", 0));
        String sku = JsonUtils.str(body, "sku", "");

        jdbc.update(
                "INSERT INTO inbound_grns (id, tenant_id, grn_number, po_number, supplier, warehouse_id, sku, received_qty, expected_qty, dock, putaway_bin, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PUTAWAY_COMPLETED')",
                id, ctx.tenantId(), grnNum, JsonUtils.str(body, "poNumber", ""),
                JsonUtils.str(body, "supplier", ""), whId, sku, received,
                JsonUtils.intVal(body, "expectedQty", received), JsonUtils.str(body, "dock", "DOCK-1"),
                JsonUtils.str(body, "putawayBin", "A-01-01")
        );
        if (received > 0) {
            jdbc.update(
                    "UPDATE inventory_balances SET on_hand = on_hand + ?, available = available + ?, version = version + 1, updated_at = NOW() " +
                            "WHERE tenant_id = ? AND sku = ? AND warehouse_id = ?",
                    received, received, ctx.tenantId(), sku, whId
            );
            jdbc.update(
                    "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) " +
                            "VALUES (?, ?, ?, ?, 'GRN_INBOUND', ?, 'GRN', ?, 'Inbound putaway completed', ?)",
                    UUID.randomUUID().toString(), ctx.tenantId(), sku, whId, received, grnNum, ctx.email()
            );
        }
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_WMS_WAREHOUSE, grnNum,
                "GRN_RECEIVED", "WMS", "Received " + received + "x " + sku + " (" + grnNum + ")",
                Map.of("grnNumber", grnNum, "sku", sku, "qty", received));
        return ApiResponse.ok(Map.of("id", id, "grnNumber", grnNum, "status", "PUTAWAY_COMPLETED"));
    }

    @GetMapping({"/wms/waves", "/warehouses/waves"})
    public ApiResponse<List<Map<String, Object>>> listWaves() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, wave_number AS \"waveNumber\", warehouse_id AS \"warehouseId\", zone, order_ids AS \"orderIds\", " +
                        "units, picker_team AS \"pickerTeam\", progress_pct AS \"progressPct\", strategy, status " +
                        "FROM picking_waves WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping({"/wms/waves", "/warehouses/waves"})
    @Transactional
    public ApiResponse<Map<String, Object>> releaseWave(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_WAVE);
        String whId = JsonUtils.str(body, "warehouseId", "");
        guard.assertWarehouseScope(ctx, whId);
        List<String> orderIds = JsonUtils.readStringList(body.get("orderIds"));
        String id = UUID.randomUUID().toString();
        String waveNum = "WV-" + (1000 + new Random().nextInt(9000));
        jdbc.update(
                "INSERT INTO picking_waves (id, tenant_id, wave_number, warehouse_id, zone, order_ids, units, picker_team, progress_pct, strategy, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, 0, ?, 'RELEASED')",
                id, ctx.tenantId(), waveNum, whId, JsonUtils.str(body, "zone", "ZONE-A"),
                JsonUtils.toJson(orderIds), JsonUtils.intVal(body, "units", orderIds.size() * 2),
                JsonUtils.str(body, "pickerTeam", "Team Alpha"), JsonUtils.str(body, "strategy", "Batch Pick")
        );
        for (String orderId : orderIds) {
            jdbc.update("UPDATE sales_orders SET status = 'PICKING', wave_number = ?, updated_at = NOW() WHERE tenant_id = ? AND id = ?",
                    waveNum, ctx.tenantId(), orderId);
        }
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_WMS_WAREHOUSE, waveNum,
                "WAVE_RELEASED", "WMS", "Released wave " + waveNum + " with " + orderIds.size() + " orders",
                Map.of("waveNumber", waveNum, "orderIds", orderIds));
        return ApiResponse.ok(Map.of("id", id, "waveNumber", waveNum, "status", "RELEASED"));
    }

    @GetMapping({"/wms/yard-appointments", "/warehouses/yard-appointments"})
    public ApiResponse<List<Map<String, Object>>> listYard() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, appointment_number AS \"appointmentNumber\", carrier, trailer_id AS \"trailerId\", " +
                        "warehouse_id AS \"warehouseId\", dock, type, scheduled_time AS \"scheduledTime\", " +
                        "po_or_manifest AS \"poOrManifest\", status FROM yard_appointments WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping({"/wms/yard-appointments", "/warehouses/yard-appointments"})
    @Transactional
    public ApiResponse<Map<String, Object>> createYard(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_WAVE);
        String id = UUID.randomUUID().toString();
        String apptNum = "YRD-" + (1000 + new Random().nextInt(9000));
        jdbc.update(
                "INSERT INTO yard_appointments (id, tenant_id, appointment_number, carrier, trailer_id, warehouse_id, dock, type, scheduled_time, po_or_manifest, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED')",
                id, ctx.tenantId(), apptNum, JsonUtils.str(body, "carrier", "Delhivery"),
                JsonUtils.str(body, "trailerId", "TRL-01"), JsonUtils.str(body, "warehouseId", ""),
                JsonUtils.str(body, "dock", "DOCK-2"), JsonUtils.str(body, "type", "INBOUND"),
                JsonUtils.str(body, "scheduledTime", "14:00"), JsonUtils.str(body, "poOrManifest", "")
        );
        return ApiResponse.ok(Map.of("id", id, "appointmentNumber", apptNum, "status", "SCHEDULED"));
    }

    // ============ RF PACK-SHIP STATION ============

    @GetMapping("/wms/rf/sessions")
    public ApiResponse<List<Map<String, Object>>> listRfSessions() {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_RF);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, mode, reference_id AS \"referenceId\", reference_number AS \"referenceNumber\", " +
                        "warehouse_id AS \"warehouseId\", operator_email AS \"operatorEmail\", scanned_lines AS \"scannedLines\", " +
                        "scanned_serials AS \"scannedSerials\", status, locked_until AS \"lockedUntil\" " +
                        "FROM rf_sessions WHERE tenant_id = ? ORDER BY updated_at DESC LIMIT 50",
                ctx.tenantId()
        ));
    }

    @PostMapping("/wms/rf/sessions/start")
    @Transactional
    public ApiResponse<Map<String, Object>> startRfSession(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_RF);
        String refId = JsonUtils.str(body, "referenceId", "");
        String mode = JsonUtils.str(body, "mode", "PACK");
        if (refId.isBlank()) throw new ApiException("VALIDATION_ERROR", "referenceId is required", HttpStatus.BAD_REQUEST);

        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT * FROM rf_sessions WHERE tenant_id = ? AND reference_id = ? AND status = 'ACTIVE' AND locked_until > NOW()",
                ctx.tenantId(), refId
        );
        if (!existing.isEmpty() && !ctx.userId().equals(String.valueOf(existing.get(0).get("operator_id")))) {
            throw new ApiException(
                    "TASK_LOCKED_BY_OPERATOR",
                    "Task is currently locked by operator " + existing.get(0).get("operator_email"),
                    HttpStatus.CONFLICT
            );
        }

        List<Map<String, Object>> orders = jdbc.queryForList(
                "SELECT id, order_number, warehouse_id FROM sales_orders WHERE tenant_id = ? AND (id = ? OR order_number = ?)",
                ctx.tenantId(), refId, refId
        );
        if (orders.isEmpty()) throw new ApiException("NOT_FOUND", "Target order not found", HttpStatus.NOT_FOUND);
        Map<String, Object> order = orders.get(0);
        guard.assertWarehouseScope(ctx, String.valueOf(order.get("warehouse_id")));

        String id = existing.isEmpty() ? "rfs-" + UUID.randomUUID().toString().substring(0, 8) : String.valueOf(existing.get(0).get("id"));
        OffsetDateTime lockedUntil = Instant.now().plusSeconds(900).atOffset(ZoneOffset.UTC);
        if (existing.isEmpty()) {
            jdbc.update(
                    "INSERT INTO rf_sessions (id, tenant_id, mode, reference_id, reference_number, warehouse_id, operator_id, operator_email, scanned_lines, scanned_serials, status, locked_until) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, '[]'::jsonb, 'ACTIVE', ?)",
                    id, ctx.tenantId(), mode, order.get("id"), order.get("order_number"),
                    order.get("warehouse_id"), ctx.userId(), ctx.email(), lockedUntil
            );
        }
        return ApiResponse.ok(Map.of("id", id, "referenceNumber", order.get("order_number"), "status", "ACTIVE", "lockedUntil", lockedUntil.toString()));
    }

    @PostMapping("/wms/rf/sessions/{id}/scan")
    @Transactional
    public ApiResponse<Map<String, Object>> scanRf(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_RF);
        Map<String, Object> session = jdbc.queryForMap("SELECT * FROM rf_sessions WHERE tenant_id = ? AND id = ? FOR UPDATE", ctx.tenantId(), id);
        if (!ctx.userId().equals(String.valueOf(session.get("operator_id")))) {
            throw new ApiException("TASK_LOCKED_BY_OPERATOR", "RF session is owned by another operator", HttpStatus.CONFLICT);
        }

        String sku = JsonUtils.str(body, "sku", "");
        String serial = JsonUtils.str(body, "serial", "");
        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT sku, qty FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), session.get("reference_id")
        );
        Optional<Map<String, Object>> match = lines.stream().filter(l -> sku.equals(String.valueOf(l.get("sku")))).findFirst();
        if (match.isEmpty()) {
            throw new ApiException("RF_UNEXPECTED_SKU", "Scanned SKU " + sku + " is not part of this order", HttpStatus.UNPROCESSABLE_ENTITY);
        }

        Map<String, Object> scannedMap = new LinkedHashMap<>(JsonUtils.readMap(session.get("scanned_lines")));
        int currentQty = JsonUtils.intVal(scannedMap, sku, 0);
        int expectedQty = ((Number) match.get().get("qty")).intValue();
        if (currentQty + 1 > expectedQty) {
            throw new ApiException("RF_OVERSCAN_EXCEEDED", "Scanned quantity exceeds expected qty " + expectedQty + " for " + sku, HttpStatus.UNPROCESSABLE_ENTITY);
        }

        List<String> serials = new ArrayList<>(JsonUtils.readStringList(session.get("scanned_serials")));
        if (!serial.isBlank()) {
            if (serials.contains(serial)) {
                throw new ApiException("RF_DUPLICATE_SERIAL", "Serial " + serial + " has already been scanned", HttpStatus.CONFLICT);
            }
            serials.add(serial);
        }
        scannedMap.put(sku, currentQty + 1);

        jdbc.update(
                "UPDATE rf_sessions SET scanned_lines = ?::jsonb, scanned_serials = ?::jsonb, updated_at = NOW() WHERE id = ?",
                JsonUtils.toJson(scannedMap), JsonUtils.toJson(serials), id
        );
        return ApiResponse.ok(Map.of("id", id, "sku", sku, "scannedQty", currentQty + 1, "expectedQty", expectedQty, "scannedLines", scannedMap));
    }

    @PostMapping("/wms/rf/sessions/{id}/complete")
    @Transactional
    public ApiResponse<Map<String, Object>> completeRf(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WMS, SecurityConstants.PERM_WMS_RF);
        Map<String, Object> session = jdbc.queryForMap("SELECT * FROM rf_sessions WHERE tenant_id = ? AND id = ? FOR UPDATE", ctx.tenantId(), id);
        if (!ctx.userId().equals(String.valueOf(session.get("operator_id")))) {
            throw new ApiException("TASK_LOCKED_BY_OPERATOR", "RF session is owned by another operator", HttpStatus.CONFLICT);
        }

        Map<String, Object> scannedMap = JsonUtils.readMap(session.get("scanned_lines"));
        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT sku, qty FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), session.get("reference_id")
        );
        for (Map<String, Object> l : lines) {
            String sku = String.valueOf(l.get("sku"));
            int expected = ((Number) l.get("qty")).intValue();
            int actual = JsonUtils.intVal(scannedMap, sku, 0);
            if (actual < expected) {
                throw new ApiException("RF_INCOMPLETE_SCAN", "Incomplete scan for SKU " + sku + " (" + actual + "/" + expected + ")", HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }

        String awb = "AWB-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String carrier = body == null ? "BlueDart" : JsonUtils.str(body, "carrier", "BlueDart");
        double weight = body == null ? 1.5 : JsonUtils.doubleVal(body, "packedWeightKg", 1.5);
        String boxType = body == null ? "MEDIUM_BOX" : JsonUtils.str(body, "boxType", "MEDIUM_BOX");

        jdbc.update("UPDATE rf_sessions SET status = 'COMPLETED', updated_at = NOW() WHERE id = ?", id);
        jdbc.update(
                "UPDATE sales_orders SET status = 'SHIPPED', awb = ?, carrier = ?, packed_weight_kg = ?, box_type = ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                awb, carrier, weight, boxType, session.get("reference_id")
        );
        jdbc.update(
                "INSERT INTO shipments (id, tenant_id, awb, order_number, carrier, service, manifest, destination, eta, cost, weight_kg, status) " +
                        "VALUES (?, ?, ?, ?, ?, 'EXPRESS', ?, 'Destination Hub', '2d', 12.5, ?, 'IN_TRANSIT')",
                UUID.randomUUID().toString(), ctx.tenantId(), awb, session.get("reference_number"),
                carrier, "MAN-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), weight
        );
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_TMS_SHIPMENTS, awb,
                "ORDER_PACKED_SHIPPED", "WMS", "RF Pack-Ship completed " + session.get("reference_number") + " (" + awb + ")",
                Map.of("sessionId", id, "awb", awb, "carrier", carrier));
        return ApiResponse.ok(Map.of("id", id, "status", "COMPLETED", "awb", awb, "carrier", carrier));
    }
}
