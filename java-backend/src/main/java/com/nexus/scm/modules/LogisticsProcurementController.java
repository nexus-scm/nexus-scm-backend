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
@RequestMapping("/api/v1")
public class LogisticsProcurementController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public LogisticsProcurementController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    @GetMapping("/logistics/shipments")
    public ApiResponse<List<Map<String, Object>>> listShipments() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_TMS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, awb, order_number AS \"orderNumber\", carrier, service, manifest, destination, eta, cost, " +
                        "weight_kg AS \"weightKg\", attempts, ndr_reason AS \"ndrReason\", manifest_closed AS \"manifestClosed\", status " +
                        "FROM shipments WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @GetMapping("/logistics/rates")
    public ApiResponse<List<Map<String, Object>>> listRates(@RequestParam(defaultValue = "1.0") double weightKg) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_TMS);
        List<Map<String, Object>> cards = jdbc.queryForList(
                "SELECT id, carrier, service, base_rate AS \"baseRate\", per_kg_rate AS \"perKgRate\", eta_days AS \"etaDays\", " +
                        "reliability_pct AS \"reliabilityPct\", zones FROM carrier_rate_cards WHERE tenant_id = ?",
                ctx.tenantId()
        );
        return ApiResponse.ok(cards.stream().map(c -> {
            double base = ((Number) c.get("baseRate")).doubleValue();
            double perKg = ((Number) c.get("perKgRate")).doubleValue();
            Map<String, Object> m = new LinkedHashMap<>(c);
            m.put("estimatedCost", Math.round((base + perKg * weightKg) * 100.0) / 100.0);
            m.put("zones", JsonUtils.readStringList(c.get("zones")));
            return m;
        }).toList());
    }

    @PostMapping("/logistics/shipments/{id}/close-manifest")
    @Transactional
    public ApiResponse<Map<String, Object>> closeManifest(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_TMS, SecurityConstants.PERM_TMS_DISPATCH);
        Map<String, Object> s = jdbc.queryForMap("SELECT * FROM shipments WHERE tenant_id = ? AND (id = ? OR awb = ?)", ctx.tenantId(), id, id);
        if (Boolean.TRUE.equals(s.get("manifest_closed"))) {
            throw new ApiException("MANIFEST_ALREADY_CLOSED", "Manifest for shipment " + s.get("awb") + " is already closed", HttpStatus.CONFLICT);
        }
        jdbc.update("UPDATE shipments SET manifest_closed = TRUE WHERE id = ?", s.get("id"));
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_TMS_LOGISTICS, String.valueOf(s.get("awb")),
                "MANIFEST_CLOSED", "TMS", "Closed manifest " + s.get("manifest"), Map.of("shipmentId", s.get("id")));
        return ApiResponse.ok(Map.of("id", s.get("id"), "manifestClosed", true));
    }

    @PostMapping("/logistics/shipments/{id}/ndr-action")
    @Transactional
    public ApiResponse<Map<String, Object>> ndrAction(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_TMS, SecurityConstants.PERM_TMS_DISPATCH);
        String action = JsonUtils.str(body, "action", "REATTEMPT").toUpperCase();
        Map<String, Object> s = jdbc.queryForMap("SELECT * FROM shipments WHERE tenant_id = ? AND (id = ? OR awb = ?)", ctx.tenantId(), id, id);
        String shipmentId = String.valueOf(s.get("id"));

        if ("CONVERT_RTO".equals(action)) {
            jdbc.update("UPDATE shipments SET status = 'RTO_INITIATED' WHERE id = ?", shipmentId);
            List<Map<String, Object>> existingRma = jdbc.queryForList(
                    "SELECT id, rma_number FROM returns WHERE source_shipment_id = ?", shipmentId
            );
            if (!existingRma.isEmpty()) {
                return ApiResponse.ok(Map.of(
                        "shipmentId", shipmentId,
                        "status", "RTO_INITIATED",
                        "rmaId", existingRma.get(0).get("id"),
                        "rmaNumber", existingRma.get(0).get("rma_number"),
                        "idempotent", true
                ));
            }
            String rmaId = "rma-" + UUID.randomUUID().toString().substring(0, 8);
            String rmaNum = "RMA-RTO-" + (1000 + new Random().nextInt(9000));
            String orderNum = String.valueOf(s.get("order_number"));
            List<Map<String, Object>> ordLines = jdbc.queryForList(
                    "SELECT l.sku, l.qty, o.warehouse_id FROM sales_orders o JOIN sales_order_lines l ON l.order_id = o.id WHERE o.tenant_id = ? AND o.order_number = ? LIMIT 1",
                    ctx.tenantId(), orderNum
            );
            String sku = ordLines.isEmpty() ? "SKU-UNKNOWN" : String.valueOf(ordLines.get(0).get("sku"));
            String whId = ordLines.isEmpty() ? "" : String.valueOf(ordLines.get(0).get("warehouse_id"));
            int qty = ordLines.isEmpty() ? 1 : ((Number) ordLines.get(0).get("qty")).intValue();

            jdbc.update(
                    "INSERT INTO returns (id, tenant_id, rma_number, order_number, sku, warehouse_id, reason, qty, refund_amount, qc_status, status, source_shipment_id) " +
                            "VALUES (?, ?, ?, ?, ?, ?, 'NDR RTO Auto-Conversion', ?, 0, 'PENDING', 'IN_TRANSIT', ?)",
                    rmaId, ctx.tenantId(), rmaNum, orderNum, sku, whId, qty, shipmentId
            );
            events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_RETURNS_RMA, rmaNum,
                    "RTO_CONVERTED_TO_RMA", "TMS", "Converted NDR shipment " + s.get("awb") + " to " + rmaNum,
                    Map.of("shipmentId", shipmentId, "rmaId", rmaId, "rmaNumber", rmaNum));
            return ApiResponse.ok(Map.of("shipmentId", shipmentId, "status", "RTO_INITIATED", "rmaId", rmaId, "rmaNumber", rmaNum, "idempotent", false));
        }

        jdbc.update("UPDATE shipments SET status = 'REATTEMPT_SCHEDULED', attempts = attempts + 1 WHERE id = ?", shipmentId);
        return ApiResponse.ok(Map.of("shipmentId", shipmentId, "status", "REATTEMPT_SCHEDULED"));
    }

    // ============ PROCUREMENT & SUPPLIERS ============

    @GetMapping("/suppliers")
    public ApiResponse<List<Map<String, Object>>> listSuppliers() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PROCUREMENT);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, code, name, category, lead_time_days AS \"leadTimeDays\", on_time_pct AS \"onTimePct\", " +
                        "quality_score AS \"qualityScore\", active_pos AS \"activePos\", payment_terms AS \"paymentTerms\", status " +
                        "FROM suppliers WHERE tenant_id = ? ORDER BY name ASC",
                ctx.tenantId()
        ));
    }

    @GetMapping("/procurement/purchase-orders")
    public ApiResponse<List<Map<String, Object>>> listPos() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PROCUREMENT);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, po_number AS \"poNumber\", supplier, warehouse_id AS \"warehouseId\", sku, qty, " +
                        "items_count AS \"itemsCount\", total_amount AS \"totalAmount\", expected_date AS \"expectedDate\", " +
                        "match_status AS \"matchStatus\", status FROM purchase_orders WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/procurement/purchase-orders")
    @Transactional
    public ApiResponse<Map<String, Object>> createPo(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PROCUREMENT);
        String id = "po-" + UUID.randomUUID().toString().substring(0, 8);
        String poNum = "PO-" + (10000 + new Random().nextInt(90000));
        double total = JsonUtils.doubleVal(body, "totalAmount", 0);
        jdbc.update(
                "INSERT INTO purchase_orders (id, tenant_id, po_number, supplier, warehouse_id, sku, qty, items_count, total_amount, expected_date, match_status, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, 'PENDING', 'DRAFT')",
                id, ctx.tenantId(), poNum, JsonUtils.str(body, "supplier", ""),
                JsonUtils.str(body, "warehouseId", ""), JsonUtils.str(body, "sku", ""),
                Math.max(1, JsonUtils.intVal(body, "qty", 1)), total,
                JsonUtils.str(body, "expectedDate", "2026-12-31")
        );
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_PROCUREMENT_PO, poNum,
                "PO_CREATED", "PROCUREMENT", "Created purchase order " + poNum, Map.of("poId", id, "totalAmount", total));
        return ApiResponse.ok(Map.of("id", id, "poNumber", poNum, "status", "DRAFT"));
    }

    @PostMapping("/procurement/purchase-orders/{id}/three-way-match")
    @Transactional
    public ApiResponse<Map<String, Object>> threeWayMatch(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_PROCUREMENT);
        Map<String, Object> po = jdbc.queryForMap("SELECT * FROM purchase_orders WHERE tenant_id = ? AND (id = ? OR po_number = ?)", ctx.tenantId(), id, id);
        int poQty = ((Number) po.get("qty")).intValue();
        double poAmt = ((Number) po.get("total_amount")).doubleValue();
        int grnQty = JsonUtils.intVal(body, "receivedQty", poQty);
        double invoiceAmt = JsonUtils.doubleVal(body, "invoiceAmount", poAmt);

        double qtyDiffPct = poQty == 0 ? 0 : Math.abs(grnQty - poQty) * 100.0 / poQty;
        double amtDiffPct = poAmt == 0 ? 0 : Math.abs(invoiceAmt - poAmt) * 100.0 / poAmt;
        boolean matched = qtyDiffPct <= 1.0 && amtDiffPct <= 1.0;
        String matchStatus = matched ? "MATCHED" : "VARIANCE";
        jdbc.update("UPDATE purchase_orders SET match_status = ?, status = ? WHERE id = ?",
                matchStatus, matched ? "APPROVED" : "ON_HOLD", po.get("id"));
        return ApiResponse.ok(Map.of(
                "poNumber", po.get("po_number"),
                "matchStatus", matchStatus,
                "qtyVariancePct", Math.round(qtyDiffPct * 100.0) / 100.0,
                "amountVariancePct", Math.round(amtDiffPct * 100.0) / 100.0
        ));
    }
}
