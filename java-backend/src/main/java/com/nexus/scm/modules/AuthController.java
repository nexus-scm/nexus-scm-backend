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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private final JdbcTemplate jdbc;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final SecurityGuard guard;
    private final AuditService audit;
    private final EventBusService events;

    public AuthController(
            JdbcTemplate jdbc,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            SecurityGuard guard,
            AuditService audit,
            EventBusService events
    ) {
        this.jdbc = jdbc;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.guard = guard;
        this.audit = audit;
        this.events = events;
    }

    @PostMapping("/auth/login")
    @Transactional
    public ApiResponse<Map<String, Object>> login(@RequestBody Map<String, Object> body) {
        String email = JsonUtils.str(body, "email", "").toLowerCase();
        String password = JsonUtils.str(body, "password", "");
        if (email.isBlank() || password.isBlank()) {
            throw new ApiException("VALIDATION_ERROR", "Email and password are required", HttpStatus.BAD_REQUEST);
        }

        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT id, tenant_id, full_name, email, password_hash, role, warehouse_scope, mfa_enabled, status, token_version " +
                        "FROM tenant_users WHERE LOWER(email) = ?",
                email
        );
        if (users.isEmpty()) {
            throw new ApiException("INVALID_CREDENTIALS", "Invalid email or password", HttpStatus.UNAUTHORIZED);
        }
        Map<String, Object> user = users.get(0);
        if (!passwordEncoder.matches(password, String.valueOf(user.get("password_hash")))) {
            throw new ApiException("INVALID_CREDENTIALS", "Invalid email or password", HttpStatus.UNAUTHORIZED);
        }
        if (!"ACTIVE".equals(String.valueOf(user.get("status")))) {
            throw new ApiException("USER_SUSPENDED", "Account is not active", HttpStatus.FORBIDDEN);
        }

        String userId = String.valueOf(user.get("id"));
        String tenantId = String.valueOf(user.get("tenant_id"));
        String role = String.valueOf(user.get("role"));
        int tokenVersion = user.get("token_version") instanceof Number n ? n.intValue() : 1;

        List<Map<String, Object>> tenants = jdbc.queryForList("SELECT * FROM tenants WHERE id = ?", tenantId);
        if (tenants.isEmpty()) {
            throw new ApiException("TENANT_NOT_FOUND", "Tenant workspace missing", HttpStatus.NOT_FOUND);
        }
        Map<String, Object> tenant = formatTenant(tenants.get(0));
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(role) && "SUSPENDED".equals(tenant.get("status"))) {
            throw new ApiException("TENANT_SUSPENDED", "Tenant workspace is currently suspended", HttpStatus.FORBIDDEN);
        }

        String accessToken = jwtService.signAccessToken(userId, tenantId, email, role, tokenVersion, null);
        String refreshToken = jwtService.generateOpaqueToken();
        String refreshHash = JwtService.sha256Hex(refreshToken);
        String familyId = UUID.randomUUID().toString();
        OffsetDateTime expiresAt = Instant.now().plusSeconds(jwtService.getRefreshTtlSeconds()).atOffset(ZoneOffset.UTC);

        jdbc.update(
                "INSERT INTO refresh_tokens (id, tenant_id, user_id, token_hash, family_id, expires_at) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), tenantId, userId, refreshHash, familyId, expiresAt
        );
        jdbc.update("UPDATE tenant_users SET last_active = NOW() WHERE id = ?", userId);
        audit.record(tenantId, email, role, null, "AUTH_LOGIN_SUCCESS", userId, "INFO", null, null, Map.of());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accessToken", accessToken);
        data.put("refreshToken", refreshToken);
        data.put("user", formatUser(user));
        data.put("tenant", tenant);
        return ApiResponse.ok(data, "Login successful");
    }

    @PostMapping("/auth/refresh")
    @Transactional
    public ApiResponse<Map<String, Object>> refresh(@RequestBody Map<String, Object> body) {
        String rawRefresh = JsonUtils.str(body, "refreshToken", "");
        if (rawRefresh.isBlank()) {
            throw new ApiException("VALIDATION_ERROR", "refreshToken is required", HttpStatus.BAD_REQUEST);
        }
        String tokenHash = JwtService.sha256Hex(rawRefresh);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, tenant_id, user_id, family_id, expires_at, revoked, replaced_by_hash FROM refresh_tokens WHERE token_hash = ?",
                tokenHash
        );
        if (rows.isEmpty()) {
            throw new ApiException("INVALID_REFRESH_TOKEN", "Refresh token is invalid", HttpStatus.UNAUTHORIZED);
        }
        Map<String, Object> row = rows.get(0);
        String familyId = String.valueOf(row.get("family_id"));
        String tenantId = String.valueOf(row.get("tenant_id"));
        String userId = String.valueOf(row.get("user_id"));

        if (Boolean.TRUE.equals(row.get("revoked")) || row.get("replaced_by_hash") != null) {
            jdbc.update("UPDATE refresh_tokens SET revoked = TRUE WHERE family_id = ?", familyId);
            jdbc.update("UPDATE tenant_users SET token_version = token_version + 1 WHERE id = ?", userId);
            audit.record(tenantId, "user:" + userId, "SYSTEM", null, "REFRESH_TOKEN_REUSE_DETECTED", familyId, "SECURITY", null, null, Map.of());
            throw new ApiException(
                    "REFRESH_TOKEN_REUSE_DETECTED",
                    "Refresh token reuse detected. All sessions in this family have been revoked.",
                    HttpStatus.UNAUTHORIZED
            );
        }

        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT id, email, role, status, token_version FROM tenant_users WHERE id = ?",
                userId
        );
        if (users.isEmpty() || !"ACTIVE".equals(String.valueOf(users.get(0).get("status")))) {
            throw new ApiException("USER_SUSPENDED", "User account is not active", HttpStatus.UNAUTHORIZED);
        }
        Map<String, Object> user = users.get(0);
        String newAccess = jwtService.signAccessToken(
                userId,
                tenantId,
                String.valueOf(user.get("email")),
                String.valueOf(user.get("role")),
                user.get("token_version") instanceof Number n ? n.intValue() : 1,
                null
        );
        String newRefresh = jwtService.generateOpaqueToken();
        String newHash = JwtService.sha256Hex(newRefresh);
        OffsetDateTime expiresAt = Instant.now().plusSeconds(jwtService.getRefreshTtlSeconds()).atOffset(ZoneOffset.UTC);

        jdbc.update(
                "UPDATE refresh_tokens SET revoked = TRUE, replaced_by_hash = ? WHERE id = ?",
                newHash, row.get("id")
        );
        jdbc.update(
                "INSERT INTO refresh_tokens (id, tenant_id, user_id, token_hash, family_id, expires_at) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), tenantId, userId, newHash, familyId, expiresAt
        );
        return ApiResponse.ok(Map.of("accessToken", newAccess, "refreshToken", newRefresh));
    }

    @PostMapping("/auth/logout")
    @Transactional
    public ApiResponse<Map<String, Object>> logout(@RequestBody(required = false) Map<String, Object> body) {
        if (body != null) {
            String rawRefresh = JsonUtils.str(body, "refreshToken", "");
            if (!rawRefresh.isBlank()) {
                jdbc.update(
                        "UPDATE refresh_tokens SET revoked = TRUE WHERE token_hash = ?",
                        JwtService.sha256Hex(rawRefresh)
                );
            }
        }
        return ApiResponse.ok(Map.of("loggedOut", true), "Session revoked");
    }

    @PostMapping("/auth/forgot-password")
    @Transactional
    public ApiResponse<Map<String, Object>> forgotPassword(@RequestBody Map<String, Object> body) {
        String email = JsonUtils.str(body, "email", "").toLowerCase();
        if (!email.isBlank()) {
            List<Map<String, Object>> users = jdbc.queryForList(
                    "SELECT id, tenant_id FROM tenant_users WHERE LOWER(email) = ?", email
            );
            if (!users.isEmpty()) {
                String raw = jwtService.generateOpaqueToken();
                jdbc.update(
                        "INSERT INTO password_reset_tokens (id, tenant_id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?, ?)",
                        UUID.randomUUID().toString(),
                        users.get(0).get("tenant_id"),
                        users.get(0).get("id"),
                        JwtService.sha256Hex(raw),
                        Instant.now().plusSeconds(3600).atOffset(ZoneOffset.UTC)
                );
            }
        }
        return ApiResponse.ok(
                Map.of("accepted", true),
                "If an account exists for that email, a reset link has been queued."
        );
    }

    @GetMapping("/auth/me")
    public ApiResponse<Map<String, Object>> me() {
        AuthContext ctx = guard.current();
        Map<String, Object> tenantRow = jdbc.queryForMap("SELECT * FROM tenants WHERE id = ?", ctx.tenantId());
        Map<String, Object> userMap = new LinkedHashMap<>();
        userMap.put("id", ctx.userId());
        userMap.put("tenantId", ctx.tenantId());
        userMap.put("fullName", ctx.fullName());
        userMap.put("email", ctx.email());
        userMap.put("role", ctx.role());
        userMap.put("warehouseScope", ctx.warehouseScope());
        userMap.put("impersonatedBy", ctx.impersonatedBy());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("user", userMap);
        data.put("tenant", formatTenant(tenantRow));
        data.put("permissions", ctx.permissions());
        data.put("enabledModules", ctx.enabledModules());
        return ApiResponse.ok(data);
    }

    @GetMapping("/users/me/preferences")
    public ApiResponse<Map<String, Object>> getPreferences() {
        AuthContext ctx = guard.requireActiveTenant();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT widgets FROM dashboard_layouts WHERE tenant_id = ? AND user_id = ?",
                ctx.tenantId(), ctx.userId()
        );
        return ApiResponse.ok(Map.of(
                "userId", ctx.userId(),
                "widgets", rows.isEmpty() ? List.of() : JsonUtils.readMapList(rows.get(0).get("widgets"))
        ));
    }

    @PutMapping("/users/me/preferences")
    @Transactional
    public ApiResponse<Map<String, Object>> savePreferences(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireActiveTenant();
        String json = JsonUtils.toJson(body.getOrDefault("widgets", List.of()));
        jdbc.update(
                "INSERT INTO dashboard_layouts (id, tenant_id, user_id, widgets, updated_at) " +
                        "VALUES (?, ?, ?, ?::jsonb, NOW()) " +
                        "ON CONFLICT (tenant_id, user_id) DO UPDATE SET widgets = EXCLUDED.widgets, updated_at = NOW()",
                UUID.randomUUID().toString(), ctx.tenantId(), ctx.userId(), json
        );
        return ApiResponse.ok(Map.of("saved", true));
    }

    @GetMapping("/workspaces")
    public ApiResponse<List<Map<String, Object>>> workspaces() {
        AuthContext ctx = guard.current();
        if (SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())) {
            return ApiResponse.ok(jdbc.queryForList("SELECT * FROM tenants ORDER BY name ASC")
                    .stream().map(AuthController::formatTenant).toList());
        }
        return ApiResponse.ok(jdbc.queryForList("SELECT * FROM tenants WHERE id = ?", ctx.tenantId())
                .stream().map(AuthController::formatTenant).toList());
    }

    @GetMapping("/notifications")
    public ApiResponse<List<Map<String, Object>>> notifications() {
        AuthContext ctx = guard.requireActiveTenant();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, title, message, type, entity_type AS \"entityType\", entity_id AS \"entityId\", status, created_at AS \"createdAt\" " +
                        "FROM notifications WHERE tenant_id = ? ORDER BY created_at DESC LIMIT 50",
                ctx.tenantId()
        );
        return ApiResponse.ok(rows);
    }

    @PostMapping("/notifications/{id}/approve")
    @Transactional
    public ApiResponse<Map<String, Object>> approveNotification(@PathVariable String id) {
        AuthContext ctx = guard.requireActiveTenant();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM notifications WHERE tenant_id = ? AND id = ?",
                ctx.tenantId(), id
        );
        if (rows.isEmpty()) {
            throw new ApiException("NOT_FOUND", "Notification not found", HttpStatus.NOT_FOUND);
        }
        Map<String, Object> n = rows.get(0);
        String entityType = String.valueOf(n.get("entity_type"));
        String entityId = String.valueOf(n.get("entity_id"));

        if ("PURCHASE_ORDER".equalsIgnoreCase(entityType) || "PO".equalsIgnoreCase(entityType)) {
            jdbc.update("UPDATE purchase_orders SET status = 'APPROVED' WHERE tenant_id = ? AND id = ?", ctx.tenantId(), entityId);
        } else if ("SETTLEMENT".equalsIgnoreCase(entityType)) {
            jdbc.update("UPDATE settlements SET status = 'RECONCILED' WHERE tenant_id = ? AND id = ?", ctx.tenantId(), entityId);
        } else if ("ORDER".equalsIgnoreCase(entityType)) {
            jdbc.update("UPDATE sales_orders SET status = 'ALLOCATED', updated_at = NOW() WHERE tenant_id = ? AND id = ? AND status = 'NEW'",
                    ctx.tenantId(), entityId);
        }

        jdbc.update("UPDATE notifications SET status = 'APPROVED' WHERE tenant_id = ? AND id = ?", ctx.tenantId(), id);
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_WORKFLOW_AUTOMATION, id,
                "NOTIFICATION_APPROVED", "WORKFLOWS", "Approved " + entityType + " " + entityId,
                Map.of("notificationId", id, "entityType", entityType, "entityId", entityId));
        audit.record(ctx, "NOTIFICATION_APPROVE", id, "INFO", Map.of("entityType", entityType, "entityId", entityId));
        return ApiResponse.ok(Map.of("id", id, "status", "APPROVED", "entityType", entityType, "entityId", entityId));
    }

    @GetMapping("/search")
    public ApiResponse<Map<String, Object>> search(@RequestParam(defaultValue = "") String q) {
        AuthContext ctx = guard.requireActiveTenant();
        String like = "%" + q.trim().toLowerCase() + "%";
        List<Map<String, Object>> orders = jdbc.queryForList(
                "SELECT id, order_number AS \"orderNumber\", customer, status FROM sales_orders " +
                        "WHERE tenant_id = ? AND (LOWER(order_number) LIKE ? OR LOWER(customer) LIKE ?) LIMIT 10",
                ctx.tenantId(), like, like
        );
        List<Map<String, Object>> inventory = jdbc.queryForList(
                "SELECT id, sku, name, warehouse_id AS \"warehouseId\", available FROM inventory_balances " +
                        "WHERE tenant_id = ? AND (LOWER(sku) LIKE ? OR LOWER(name) LIKE ?) LIMIT 10",
                ctx.tenantId(), like, like
        );
        List<Map<String, Object>> shipments = jdbc.queryForList(
                "SELECT id, awb, order_number AS \"orderNumber\", carrier, status FROM shipments " +
                        "WHERE tenant_id = ? AND (LOWER(awb) LIKE ? OR LOWER(order_number) LIKE ?) LIMIT 10",
                ctx.tenantId(), like, like
        );
        return ApiResponse.ok(Map.of("orders", orders, "inventory", inventory, "shipments", shipments));
    }

    public static Map<String, Object> formatUser(Map<String, Object> u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.get("id"));
        m.put("tenantId", u.get("tenant_id"));
        m.put("fullName", u.get("full_name"));
        m.put("email", u.get("email"));
        m.put("role", u.get("role"));
        m.put("warehouseScope", u.get("warehouse_scope"));
        m.put("mfaEnabled", Boolean.TRUE.equals(u.get("mfa_enabled")));
        m.put("status", u.get("status"));
        return m;
    }

    public static Map<String, Object> formatTenant(Map<String, Object> t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.get("id"));
        m.put("code", t.get("code"));
        m.put("name", t.get("name"));
        m.put("portalName", t.get("portal_name"));
        m.put("accentColor", t.get("accent_color"));
        m.put("plan", t.get("plan"));
        m.put("region", t.get("region"));
        m.put("activeUsers", t.get("active_users"));
        m.put("seatLimit", t.get("seat_limit"));
        m.put("monthlyOrders", t.get("monthly_orders"));
        m.put("orderQuota", t.get("order_quota"));
        m.put("mrr", t.get("mrr"));
        m.put("customDomain", t.get("custom_domain"));
        m.put("ssoEnabled", Boolean.TRUE.equals(t.get("sso_enabled")));
        m.put("mfaRequired", Boolean.TRUE.equals(t.get("mfa_required")));
        m.put("enabledModules", JsonUtils.readStringList(t.get("enabled_modules")));
        m.put("status", t.get("status"));
        return m;
    }
}
