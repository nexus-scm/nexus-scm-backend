package com.nexus.scm.security;

import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final JdbcTemplate jdbc;

    public JwtAuthFilter(JwtService jwtService, JdbcTemplate jdbc) {
        this.jwtService = jwtService;
        this.jdbc = jdbc;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String apiKey = request.getHeader("X-API-Key");
        if (apiKey != null && !apiKey.isBlank()) {
            if (!authenticateApiKey(apiKey.trim(), request, response)) {
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        String token = extractBearerToken(request);
        if (token == null || token.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            Claims claims = jwtService.verify(token);
            String userId = claims.getSubject();
            String tenantId = String.valueOf(claims.get("tenantId"));
            String impersonatedBy = claims.get("impersonatedBy") == null ? null : String.valueOf(claims.get("impersonatedBy"));
            int tokenVersion = claims.get("tv") instanceof Number n ? n.intValue() : 1;

            List<Map<String, Object>> users = jdbc.queryForList(
                    "SELECT id, tenant_id, email, full_name, role, warehouse_scope, status, token_version " +
                            "FROM tenant_users WHERE id = ?",
                    userId
            );
            if (users.isEmpty()) {
                writeUnauthorized(response, "UNAUTHORIZED", "User account no longer exists");
                return;
            }
            Map<String, Object> user = users.get(0);
            if (!"ACTIVE".equals(String.valueOf(user.get("status")))) {
                writeUnauthorized(response, "USER_SUSPENDED", "User account is not active");
                return;
            }
            int dbTokenVersion = user.get("token_version") instanceof Number n ? n.intValue() : 1;
            if (impersonatedBy == null && dbTokenVersion != tokenVersion) {
                writeUnauthorized(response, "SESSION_REVOKED", "Session has been revoked. Please sign in again.");
                return;
            }

            List<Map<String, Object>> tenants = jdbc.queryForList(
                    "SELECT id, status, enabled_modules FROM tenants WHERE id = ?",
                    tenantId
            );
            if (tenants.isEmpty()) {
                writeUnauthorized(response, "TENANT_NOT_FOUND", "Tenant record not found");
                return;
            }
            Map<String, Object> tenant = tenants.get(0);
            String effectiveRole = impersonatedBy != null
                    ? SecurityConstants.ROLE_TENANT_ADMIN
                    : String.valueOf(user.get("role"));
            String tenantStatus = String.valueOf(tenant.get("status"));
            List<String> enabledModules = JsonUtils.readStringList(tenant.get("enabled_modules"));
            List<String> permissions = resolvePermissions(tenantId, effectiveRole);

            AuthContext ctx = new AuthContext(
                    String.valueOf(user.get("id")),
                    tenantId,
                    String.valueOf(user.get("email")),
                    String.valueOf(user.get("full_name")),
                    effectiveRole,
                    user.get("warehouse_scope") == null ? null : String.valueOf(user.get("warehouse_scope")),
                    tenantStatus,
                    impersonatedBy,
                    permissions,
                    enabledModules,
                    false
            );

            setAuthentication(ctx);
            filterChain.doFilter(request, response);
        } catch (Exception e) {
            writeUnauthorized(response, "INVALID_TOKEN", "Invalid or expired access token");
        }
    }

    private boolean authenticateApiKey(String rawKey, HttpServletRequest request, HttpServletResponse response) throws IOException {
        String keyHash = JwtService.sha256Hex(rawKey);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT k.id, k.tenant_id, k.name, k.scopes, k.revoked, t.status AS tenant_status, t.enabled_modules " +
                        "FROM api_keys k JOIN tenants t ON t.id = k.tenant_id WHERE k.key_hash = ?",
                keyHash
        );
        if (rows.isEmpty() || Boolean.TRUE.equals(rows.get(0).get("revoked"))) {
            writeUnauthorized(response, "INVALID_API_KEY", "Invalid or revoked API key");
            return false;
        }
        Map<String, Object> row = rows.get(0);
        String keyId = String.valueOf(row.get("id"));
        String tenantId = String.valueOf(row.get("tenant_id"));
        jdbc.update("UPDATE api_keys SET last_used_at = NOW() WHERE id = ?", keyId);

        List<String> scopes = JsonUtils.readStringList(row.get("scopes"));
        List<String> permissions = scopes.isEmpty() ? SecurityConstants.ALL_PERMISSIONS : scopes;
        List<String> enabledModules = JsonUtils.readStringList(row.get("enabled_modules"));

        AuthContext ctx = new AuthContext(
                "apikey:" + keyId,
                tenantId,
                "apikey-" + keyId + "@nexus.local",
                String.valueOf(row.get("name")),
                SecurityConstants.ROLE_VP_SUPPLY_CHAIN,
                null,
                String.valueOf(row.get("tenant_status")),
                null,
                permissions,
                enabledModules,
                true
        );
        setAuthentication(ctx);
        return true;
    }

    private List<String> resolvePermissions(String tenantId, String role) {
        if (SecurityConstants.ROLE_SUPER_ADMIN.equals(role)) {
            return SecurityConstants.ALL_PERMISSIONS;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT permissions FROM rbac_policies WHERE tenant_id = ? AND role = ?",
                tenantId, role
        );
        if (rows.isEmpty()) {
            return SecurityConstants.DEFAULT_RBAC_MATRIX.getOrDefault(role, List.of());
        }
        return JsonUtils.readStringList(rows.get(0).get("permissions"));
    }

    private void setAuthentication(AuthContext ctx) {
        var auth = new UsernamePasswordAuthenticationToken(
                ctx,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + ctx.role().toUpperCase().replaceAll("[^A-Z0-9]", "_")))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        if ("/api/v1/events/stream".equals(request.getRequestURI())) {
            return request.getParameter("token");
        }
        return null;
    }

    private void writeUnauthorized(HttpServletResponse response, String code, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JsonUtils.toJson(
                ApiResponse.error(code, message, List.of(), null, MDC.get("requestId"))
        ));
    }
}
