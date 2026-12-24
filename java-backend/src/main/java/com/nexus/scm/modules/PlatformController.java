package com.nexus.scm.modules;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.security.AuditService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.JwtService;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1/platform")
public class PlatformController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final EventBusService events;

    public PlatformController(
            JdbcTemplate jdbc,
            SecurityGuard guard,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            AuditService audit,
            EventBusService events
    ) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.events = events;
    }

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        guard.requireSuperAdmin();
        Integer activeTenants = jdbc.queryForObject("SELECT COUNT(*) FROM tenants WHERE status = 'ACTIVE'", Integer.class);
        Integer suspendedTenants = jdbc.queryForObject("SELECT COUNT(*) FROM tenants WHERE status = 'SUSPENDED'", Integer.class);
        Double activeMrr = jdbc.queryForObject("SELECT COALESCE(SUM(mrr), 0) FROM tenants WHERE status = 'ACTIVE'", Double.class);
        Integer totalOrders = jdbc.queryForObject("SELECT COALESCE(SUM(monthly_orders), 0) FROM tenants", Integer.class);
        List<Map<String, Object>> recentLogs = jdbc.queryForList(
                "SELECT id, timestamp, tenant_id AS \"tenantId\", actor_email AS \"actorEmail\", actor_role AS \"actorRole\", action, target, severity " +
                        "FROM audit_logs WHERE severity IN ('GOVERNANCE', 'SECURITY') ORDER BY timestamp DESC LIMIT 20"
        );
        return ApiResponse.ok(Map.of(
                "activeTenants", activeTenants == null ? 0 : activeTenants,
                "suspendedTenants", suspendedTenants == null ? 0 : suspendedTenants,
                "activeMrr", activeMrr == null ? 0.0 : activeMrr,
                "totalMonthlyOrders", totalOrders == null ? 0 : totalOrders,
                "recentAuditLogs", recentLogs
        ));
    }

    @GetMapping("/tenants")
    public ApiResponse<List<Map<String, Object>>> listTenants() {
        guard.requireSuperAdmin();
        return ApiResponse.ok(jdbc.queryForList("SELECT * FROM tenants ORDER BY created_at DESC")
                .stream().map(AuthController::formatTenant).toList());
    }

    @PostMapping("/tenants")
    @Transactional
    public ApiResponse<Map<String, Object>> provisionTenant(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireSuperAdmin();
        String code = JsonUtils.str(body, "code", "").toUpperCase();
        String name = JsonUtils.str(body, "name", "");
        String adminEmail = JsonUtils.str(body, "adminEmail", "admin@" + code.toLowerCase() + ".com").toLowerCase();
        if (code.isBlank() || name.isBlank()) {
            throw new ApiException("VALIDATION_ERROR", "code and name are required", HttpStatus.BAD_REQUEST);
        }

        String tenantId = "ten-" + UUID.randomUUID().toString().substring(0, 8);
        String portalName = JsonUtils.str(body, "portalName", name + " SCM");
        String accentColor = JsonUtils.str(body, "accentColor", "#2563EB");
        String plan = JsonUtils.str(body, "plan", "Growth");
        String region = JsonUtils.str(body, "region", "US-EAST");
        int seatLimit = JsonUtils.intVal(body, "seatLimit", 50);
        int orderQuota = JsonUtils.intVal(body, "orderQuota", 100000);
        double mrr = JsonUtils.doubleVal(body, "mrr", 4500.0);
        List<String> modules = body.containsKey("enabledModules")
                ? JsonUtils.readStringList(body.get("enabledModules"))
                : SecurityConstants.ALL_MODULES;

        jdbc.update(
                "INSERT INTO tenants (id, code, name, portal_name, accent_color, plan, region, seat_limit, order_quota, mrr, enabled_modules, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'ACTIVE')",
                tenantId, code, name, portalName, accentColor, plan, region, seatLimit, orderQuota, mrr, JsonUtils.toJson(modules)
        );

        String adminId = "usr-" + UUID.randomUUID().toString().substring(0, 8);
        String tempPassword = JsonUtils.str(body, "adminPassword", "ChangeMe!123");
        jdbc.update(
                "INSERT INTO tenant_users (id, tenant_id, full_name, email, password_hash, role, status) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')",
                adminId, tenantId, JsonUtils.str(body, "adminName", name + " Admin"),
                adminEmail, passwordEncoder.encode(tempPassword), SecurityConstants.ROLE_TENANT_ADMIN
        );

        for (var entry : SecurityConstants.DEFAULT_RBAC_MATRIX.entrySet()) {
            jdbc.update(
                    "INSERT INTO rbac_policies (id, tenant_id, role, permissions) VALUES (?, ?, ?, ?::jsonb)",
                    UUID.randomUUID().toString(), tenantId, entry.getKey(), JsonUtils.toJson(entry.getValue())
            );
        }

        audit.record(ctx, "TENANT_PROVISIONED", tenantId, "GOVERNANCE", Map.of("code", code, "plan", plan));
        events.enqueueOutbox(tenantId, SecurityConstants.TOPIC_PLATFORM_GOVERNANCE, tenantId,
                "TENANT_PROVISIONED", "PLATFORM", "Provisioned tenant " + name, Map.of("tenantId", tenantId, "code", code));

        return ApiResponse.ok(AuthController.formatTenant(
                jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", tenantId)
        ), "Tenant provisioned successfully");
    }

    @PatchMapping("/tenants/{id}/status")
    @Transactional
    public ApiResponse<Map<String, Object>> updateStatus(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireSuperAdmin();
        String status = JsonUtils.str(body, "status", "").toUpperCase();
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) {
            throw new ApiException("VALIDATION_ERROR", "status must be ACTIVE or SUSPENDED", HttpStatus.BAD_REQUEST);
        }
        int updated = jdbc.update("UPDATE tenants SET status = ?, updated_at = NOW() WHERE id = ?", status, id);
        if (updated == 0) throw new ApiException("NOT_FOUND", "Tenant not found", HttpStatus.NOT_FOUND);
        audit.record(ctx, "TENANT_STATUS_CHANGED", id, "GOVERNANCE", Map.of("status", status));
        events.enqueueOutbox(id, SecurityConstants.TOPIC_PLATFORM_GOVERNANCE, id,
                "TENANT_STATUS_CHANGED", "PLATFORM", "Tenant status set to " + status, Map.of("status", status));
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id)));
    }

    @PatchMapping("/tenants/{id}/plan")
    @Transactional
    public ApiResponse<Map<String, Object>> updatePlan(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireSuperAdmin();
        Map<String, Object> current = jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id);
        String plan = JsonUtils.str(body, "plan", String.valueOf(current.get("plan")));
        double mrr = JsonUtils.doubleVal(body, "mrr", ((Number) current.get("mrr")).doubleValue());
        int orderQuota = JsonUtils.intVal(body, "orderQuota", ((Number) current.get("order_quota")).intValue());
        int seatLimit = JsonUtils.intVal(body, "seatLimit", ((Number) current.get("seat_limit")).intValue());
        jdbc.update(
                "UPDATE tenants SET plan = ?, mrr = ?, order_quota = ?, seat_limit = ?, updated_at = NOW() WHERE id = ?",
                plan, mrr, orderQuota, seatLimit, id
        );
        audit.record(ctx, "TENANT_PLAN_UPDATED", id, "GOVERNANCE", Map.of("plan", plan, "mrr", mrr));
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id)));
    }

    @PatchMapping("/tenants/{id}/branding")
    @Transactional
    public ApiResponse<Map<String, Object>> updateBranding(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireSuperAdmin();
        Map<String, Object> current = jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id);
        jdbc.update(
                "UPDATE tenants SET portal_name = ?, custom_domain = ?, accent_color = ?, sso_enabled = ?, mfa_required = ?, updated_at = NOW() WHERE id = ?",
                JsonUtils.str(body, "portalName", String.valueOf(current.get("portal_name"))),
                body.containsKey("customDomain") ? body.get("customDomain") : current.get("custom_domain"),
                JsonUtils.str(body, "accentColor", String.valueOf(current.get("accent_color"))),
                JsonUtils.boolVal(body, "ssoEnabled", Boolean.TRUE.equals(current.get("sso_enabled"))),
                JsonUtils.boolVal(body, "mfaRequired", Boolean.TRUE.equals(current.get("mfa_required"))),
                id
        );
        audit.record(ctx, "TENANT_BRANDING_UPDATED", id, "GOVERNANCE", body);
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id)));
    }

    @PatchMapping("/tenants/{id}/modules")
    @Transactional
    public ApiResponse<Map<String, Object>> updateModules(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireSuperAdmin();
        List<String> modules = JsonUtils.readStringList(body.get("enabledModules")).stream()
                .filter(SecurityConstants.ALL_MODULES::contains)
                .distinct()
                .toList();
        jdbc.update("UPDATE tenants SET enabled_modules = ?::jsonb, updated_at = NOW() WHERE id = ?",
                JsonUtils.toJson(modules), id);
        audit.record(ctx, "TENANT_MODULES_UPDATED", id, "GOVERNANCE", Map.of("enabledModules", modules));
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id)));
    }

    @PostMapping("/tenants/{id}/impersonate")
    @Transactional
    public ApiResponse<Map<String, Object>> impersonate(@PathVariable String id) {
        AuthContext ctx = guard.requireSuperAdmin();
        Map<String, Object> tenant = jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", id);
        String token = jwtService.signAccessToken(
                ctx.userId(),
                id,
                ctx.email(),
                SecurityConstants.ROLE_TENANT_ADMIN,
                1,
                ctx.email()
        );
        audit.record(id, ctx.email(), SecurityConstants.ROLE_SUPER_ADMIN, ctx.email(),
                "SUPER_ADMIN_IMPERSONATION_START", id, "SECURITY", null, null, Map.of("targetTenant", id));
        return ApiResponse.ok(Map.of(
                "accessToken", token,
                "tenant", AuthController.formatTenant(tenant),
                "impersonatedBy", ctx.email(),
                "role", SecurityConstants.ROLE_TENANT_ADMIN
        ));
    }

    @PostMapping("/impersonate/exit")
    @Transactional
    public ApiResponse<Map<String, Object>> exitImpersonation() {
        AuthContext ctx = guard.current();
        if (ctx.impersonatedBy() == null) {
            throw new ApiException("BAD_REQUEST", "Current session is not an impersonation session", HttpStatus.BAD_REQUEST);
        }
        audit.record(ctx.tenantId(), ctx.impersonatedBy(), SecurityConstants.ROLE_SUPER_ADMIN, ctx.impersonatedBy(),
                "SUPER_ADMIN_IMPERSONATION_END", ctx.tenantId(), "SECURITY", null, null, Map.of());
        return ApiResponse.ok(Map.of("exited", true));
    }
}
