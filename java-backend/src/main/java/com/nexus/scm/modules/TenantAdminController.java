package com.nexus.scm.modules;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.security.AuditService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class TenantAdminController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    public TenantAdminController(JdbcTemplate jdbc, SecurityGuard guard, PasswordEncoder passwordEncoder, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @GetMapping({"/tenant/settings", "/admin/settings"})
    public ApiResponse<Map<String, Object>> getSettings() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", ctx.tenantId())));
    }

    @PutMapping({"/tenant/settings", "/admin/settings"})
    @Transactional
    public ApiResponse<Map<String, Object>> updateSettings(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        Map<String, Object> current = jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", ctx.tenantId());
        jdbc.update(
                "UPDATE tenants SET portal_name = ?, accent_color = ?, sso_enabled = ?, mfa_required = ?, updated_at = NOW() WHERE id = ?",
                JsonUtils.str(body, "portalName", String.valueOf(current.get("portal_name"))),
                JsonUtils.str(body, "accentColor", String.valueOf(current.get("accent_color"))),
                JsonUtils.boolVal(body, "ssoEnabled", Boolean.TRUE.equals(current.get("sso_enabled"))),
                JsonUtils.boolVal(body, "mfaRequired", Boolean.TRUE.equals(current.get("mfa_required"))),
                ctx.tenantId()
        );
        audit.record(ctx, "TENANT_SETTINGS_UPDATED", ctx.tenantId(), "SECURITY", body);
        return ApiResponse.ok(AuthController.formatTenant(jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", ctx.tenantId())));
    }

    @GetMapping({"/users", "/admin/users"})
    public ApiResponse<List<Map<String, Object>>> listUsers() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, tenant_id, full_name, email, role, warehouse_scope, mfa_enabled, status, last_active " +
                        "FROM tenant_users WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ).stream().map(AuthController::formatUser).toList());
    }

    @PostMapping({"/users/invite", "/admin/users/invite"})
    @Transactional
    public ApiResponse<Map<String, Object>> inviteUser(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        String email = JsonUtils.str(body, "email", "").toLowerCase();
        String fullName = JsonUtils.str(body, "fullName", "");
        String role = JsonUtils.str(body, "role", SecurityConstants.ROLE_WAREHOUSE_MANAGER);
        if (SecurityConstants.ROLE_SUPER_ADMIN.equals(role) && !SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())) {
            throw new ApiException("FORBIDDEN", "Client Tenant Admin cannot assign Platform Super Admin role", HttpStatus.FORBIDDEN);
        }
        if (email.isBlank() || fullName.isBlank()) {
            throw new ApiException("VALIDATION_ERROR", "email and fullName are required", HttpStatus.BAD_REQUEST);
        }
        String id = "usr-" + UUID.randomUUID().toString().substring(0, 8);
        String scope = body.get("warehouseScope") == null ? null : String.valueOf(body.get("warehouseScope"));
        jdbc.update(
                "INSERT INTO tenant_users (id, tenant_id, full_name, email, password_hash, role, warehouse_scope, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 'INVITED')",
                id, ctx.tenantId(), fullName, email, passwordEncoder.encode("InviteTemp!123"), role, scope
        );
        jdbc.update("UPDATE tenants SET active_users = active_users + 1 WHERE id = ?", ctx.tenantId());
        audit.record(ctx, "USER_INVITED", email, "SECURITY", Map.of("role", role));
        return ApiResponse.ok(AuthController.formatUser(jdbc.queryForMap("SELECT * FROM tenant_users WHERE id = ?", id)));
    }

    @PatchMapping({"/users/{id}/role", "/admin/users/{id}/role"})
    @Transactional
    public ApiResponse<Map<String, Object>> updateRole(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        String role = JsonUtils.str(body, "role", "");
        if (SecurityConstants.ROLE_SUPER_ADMIN.equals(role) && !SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())) {
            throw new ApiException("FORBIDDEN", "Cannot escalate user to Platform Super Admin", HttpStatus.FORBIDDEN);
        }
        int updated = jdbc.update(
                "UPDATE tenant_users SET role = ?, token_version = token_version + 1 WHERE tenant_id = ? AND id = ?",
                role, ctx.tenantId(), id
        );
        if (updated == 0) throw new ApiException("NOT_FOUND", "User not found", HttpStatus.NOT_FOUND);
        audit.record(ctx, "USER_ROLE_CHANGED", id, "SECURITY", Map.of("role", role));
        return ApiResponse.ok(Map.of("id", id, "role", role));
    }

    @PatchMapping({"/users/{id}/status", "/admin/users/{id}/status"})
    @Transactional
    public ApiResponse<Map<String, Object>> updateStatus(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        String status = JsonUtils.str(body, "status", "").toUpperCase();
        if (!List.of("ACTIVE", "INVITED", "SUSPENDED").contains(status)) {
            throw new ApiException("VALIDATION_ERROR", "Invalid user status", HttpStatus.BAD_REQUEST);
        }
        int updated = jdbc.update(
                "UPDATE tenant_users SET status = ?, token_version = token_version + 1 WHERE tenant_id = ? AND id = ?",
                status, ctx.tenantId(), id
        );
        if (updated == 0) throw new ApiException("NOT_FOUND", "User not found", HttpStatus.NOT_FOUND);
        audit.record(ctx, "USER_STATUS_CHANGED", id, "SECURITY", Map.of("status", status));
        return ApiResponse.ok(Map.of("id", id, "status", status));
    }

    @PostMapping({"/users/{id}/revoke-sessions", "/admin/users/{id}/revoke-sessions"})
    @Transactional
    public ApiResponse<Map<String, Object>> revokeSessions(@PathVariable String id) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        jdbc.update("UPDATE tenant_users SET token_version = token_version + 1 WHERE tenant_id = ? AND id = ?",
                ctx.tenantId(), id);
        jdbc.update("UPDATE refresh_tokens SET revoked = TRUE WHERE tenant_id = ? AND user_id = ?",
                ctx.tenantId(), id);
        audit.record(ctx, "USER_SESSIONS_REVOKED", id, "SECURITY", Map.of());
        return ApiResponse.ok(Map.of("id", id, "revoked", true));
    }

    @GetMapping({"/rbac/matrix", "/rbac", "/admin/rbac"})
    public ApiResponse<List<Map<String, Object>>> getRbacMatrix() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT role, permissions, updated_at AS \"updatedAt\" FROM rbac_policies WHERE tenant_id = ? ORDER BY role ASC",
                ctx.tenantId()
        );
        return ApiResponse.ok(rows.stream().map(r -> Map.<String, Object>of(
                "role", r.get("role"),
                "permissions", JsonUtils.readStringList(r.get("permissions")),
                "updatedAt", String.valueOf(r.get("updatedAt"))
        )).toList());
    }

    @PatchMapping({"/rbac/matrix", "/rbac", "/admin/rbac"})
    @Transactional
    public ApiResponse<Map<String, Object>> updateRbacMatrix(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_USER_MANAGE);
        String role = JsonUtils.str(body, "role", "");
        if (SecurityConstants.ROLE_SUPER_ADMIN.equals(role)) {
            throw new ApiException("FORBIDDEN", "Cannot modify Platform Super Admin permissions", HttpStatus.FORBIDDEN);
        }
        List<String> perms = JsonUtils.readStringList(body.get("permissions")).stream()
                .filter(SecurityConstants.ALL_PERMISSIONS::contains)
                .distinct()
                .toList();
        jdbc.update(
                "INSERT INTO rbac_policies (id, tenant_id, role, permissions, updated_at) VALUES (?, ?, ?, ?::jsonb, NOW()) " +
                        "ON CONFLICT (tenant_id, role) DO UPDATE SET permissions = EXCLUDED.permissions, updated_at = NOW()",
                UUID.randomUUID().toString(), ctx.tenantId(), role, JsonUtils.toJson(perms)
        );
        audit.record(ctx, "RBAC_MATRIX_UPDATED", role, "SECURITY", Map.of("permissions", perms));
        return ApiResponse.ok(Map.of("role", role, "permissions", perms));
    }

    @GetMapping({"/audit/logs", "/admin/audit-logs"})
    public ApiResponse<List<Map<String, Object>>> getAuditLogs(
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(required = false) String severity
    ) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        int cap = Math.min(Math.max(limit, 1), 500);
        if (severity != null && !severity.isBlank()) {
            return ApiResponse.ok(jdbc.queryForList(
                    "SELECT id, timestamp, tenant_id AS \"tenantId\", actor_email AS \"actorEmail\", actor_role AS \"actorRole\", " +
                            "impersonated_by AS \"impersonatedBy\", action, target, severity, metadata " +
                            "FROM audit_logs WHERE tenant_id = ? AND severity = ? ORDER BY timestamp DESC LIMIT ?",
                    ctx.tenantId(), severity.toUpperCase(), cap
            ));
        }
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, timestamp, tenant_id AS \"tenantId\", actor_email AS \"actorEmail\", actor_role AS \"actorRole\", " +
                        "impersonated_by AS \"impersonatedBy\", action, target, severity, metadata " +
                        "FROM audit_logs WHERE tenant_id = ? ORDER BY timestamp DESC LIMIT ?",
                ctx.tenantId(), cap
        ));
    }

    @GetMapping("/audit/logs/export.csv")
    public ResponseEntity<String> exportAuditCsv() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT timestamp, actor_email, actor_role, action, target, severity FROM audit_logs WHERE tenant_id = ? ORDER BY timestamp DESC LIMIT 1000",
                ctx.tenantId()
        );
        StringBuilder sb = new StringBuilder("timestamp,actorEmail,actorRole,action,target,severity\n");
        for (Map<String, Object> r : rows) {
            sb.append(SecurityConstants.csvCell(r.get("timestamp"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("actor_email"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("actor_role"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("action"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("target"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("severity"))).append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-logs.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(sb.toString());
    }
}
