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
@RequestMapping("/api/v1/billing")
public class BillingController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public BillingController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    @GetMapping("/settlements")
    public ApiResponse<List<Map<String, Object>>> listSettlements() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_BILLING_3PL);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, ref, channel, period, gross_amount AS \"grossAmount\", fees, net_payout AS \"netPayout\", " +
                        "variance, dispute_note AS \"disputeNote\", status FROM settlements WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/settlements/{id}/reconcile")
    @Transactional
    public ApiResponse<Map<String, Object>> reconcile(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_BILLING_3PL, SecurityConstants.PERM_BILLING_APPROVE);
        String status = body != null && "DISPUTED".equalsIgnoreCase(JsonUtils.str(body, "status", "")) ? "DISPUTED" : "RECONCILED";
        String note = body == null ? null : JsonUtils.str(body, "disputeNote", null);
        jdbc.update("UPDATE settlements SET status = ?, dispute_note = ? WHERE tenant_id = ? AND id = ?",
                status, note, ctx.tenantId(), id);
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_BILLING_FINANCE, id,
                "SETTLEMENT_" + status, "BILLING_3PL", "Settlement " + id + " marked " + status, Map.of("status", status));
        return ApiResponse.ok(Map.of("id", id, "status", status));
    }

    @GetMapping("/3pl")
    public ApiResponse<List<Map<String, Object>>> listThreePl() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_BILLING_3PL);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, client, warehouse_id AS \"warehouseId\", pallets, orders_picked AS \"ordersPicked\", " +
                        "storage_fee AS \"storageFee\", pick_pack_fee AS \"pickPackFee\", vas_fee AS \"vasFee\", " +
                        "total, invoice_no AS \"invoiceNo\", status FROM three_pl_bills WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/3pl/{id}/invoice")
    @Transactional
    public ApiResponse<Map<String, Object>> generateInvoice(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_BILLING_3PL, SecurityConstants.PERM_BILLING_APPROVE);
        String invNo = "3PL-INV-" + (10000 + new Random().nextInt(90000));
        jdbc.update("UPDATE three_pl_bills SET invoice_no = ?, status = 'INVOICED' WHERE tenant_id = ? AND id = ?",
                invNo, ctx.tenantId(), id);
        return ApiResponse.ok(Map.of("id", id, "invoiceNo", invNo, "status", "INVOICED"));
    }
}
