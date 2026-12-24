package com.nexus.scm.security;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.SecurityConstants;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class SecurityGuard {
    private final JdbcTemplate jdbc;

    public SecurityGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public AuthContext current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthContext ctx)) {
            throw new ApiException("UNAUTHORIZED", "Authentication required", HttpStatus.UNAUTHORIZED);
        }
        return ctx;
    }

    public AuthContext requireSuperAdmin() {
        AuthContext ctx = current();
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())) {
            throw new ApiException("FORBIDDEN", "Platform Super Admin role required", HttpStatus.FORBIDDEN);
        }
        return ctx;
    }

    public AuthContext requireActiveTenant() {
        AuthContext ctx = current();
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role()) && "SUSPENDED".equals(ctx.tenantStatus())) {
            throw new ApiException("TENANT_SUSPENDED", "Tenant workspace is currently suspended", HttpStatus.FORBIDDEN);
        }
        return ctx;
    }

    public AuthContext requireModule(String moduleKey) {
        AuthContext ctx = requireActiveTenant();
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role()) && !ctx.enabledModules().contains(moduleKey)) {
            throw new ApiException(
                    "MODULE_NOT_ENTITLED",
                    "Module " + moduleKey + " is not enabled for this tenant",
                    HttpStatus.FORBIDDEN
            );
        }
        return ctx;
    }

    public AuthContext requirePermission(String permissionKey) {
        AuthContext ctx = requireActiveTenant();
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role()) && !ctx.permissions().contains(permissionKey)) {
            throw new ApiException(
                    "PERMISSION_DENIED",
                    "Missing required permission: " + permissionKey,
                    HttpStatus.FORBIDDEN
            );
        }
        return ctx;
    }

    public AuthContext requireModuleAndPermission(String moduleKey, String permissionKey) {
        AuthContext ctx = requireModule(moduleKey);
        if (!SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role()) && !ctx.permissions().contains(permissionKey)) {
            throw new ApiException(
                    "PERMISSION_DENIED",
                    "Missing required permission: " + permissionKey,
                    HttpStatus.FORBIDDEN
            );
        }
        return ctx;
    }

    public void assertWarehouseScope(AuthContext ctx, String warehouseIdOrCode) {
        if (ctx.warehouseScope() == null || ctx.warehouseScope().isBlank()
                || SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())
                || SecurityConstants.ROLE_TENANT_ADMIN.equals(ctx.role())) {
            return;
        }
        String scope = ctx.warehouseScope().trim();
        if (scope.equalsIgnoreCase(warehouseIdOrCode)) {
            return;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, code FROM warehouses WHERE tenant_id = ? AND (id = ? OR LOWER(code) = LOWER(?))",
                ctx.tenantId(), warehouseIdOrCode, warehouseIdOrCode
        );
        if (!rows.isEmpty()) {
            String id = String.valueOf(rows.get(0).get("id"));
            String code = String.valueOf(rows.get(0).get("code"));
            if (scope.equalsIgnoreCase(id) || scope.equalsIgnoreCase(code)) {
                return;
            }
        }
        throw new ApiException(
                "WAREHOUSE_SCOPE_VIOLATION",
                "Access denied for warehouse outside assigned scope: " + scope,
                HttpStatus.FORBIDDEN
        );
    }

    public List<String> resolveScopedWarehouseIds(AuthContext ctx) {
        if (ctx.warehouseScope() == null || ctx.warehouseScope().isBlank()
                || SecurityConstants.ROLE_SUPER_ADMIN.equals(ctx.role())
                || SecurityConstants.ROLE_TENANT_ADMIN.equals(ctx.role())) {
            return List.of();
        }
        String scope = ctx.warehouseScope().trim();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM warehouses WHERE tenant_id = ? AND (id = ? OR LOWER(code) = LOWER(?))",
                ctx.tenantId(), scope, scope
        );
        if (rows.isEmpty()) return List.of(scope);
        return rows.stream().map(r -> String.valueOf(r.get("id"))).toList();
    }
}
