package com.nexus.shared.tenant;

import java.util.UUID;

/**
 * Holds server-verified tenant, actor, and correlation context for the current request/job thread.
 */
public final class TenantContext {

    private static final ThreadLocal<Context> HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(UUID tenantId, UUID userId, String username, boolean superAdmin, UUID correlationId) {
        HOLDER.set(new Context(tenantId, userId, username, superAdmin,
                correlationId != null ? correlationId : UUID.randomUUID()));
    }

    public static Context get() {
        return HOLDER.get();
    }

    public static UUID getTenantId() {
        Context ctx = HOLDER.get();
        return ctx != null ? ctx.tenantId() : null;
    }

    public static UUID requireTenantId() {
        UUID tenantId = getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("TenantContext is not bound for the current execution");
        }
        return tenantId;
    }

    public static UUID getUserId() {
        Context ctx = HOLDER.get();
        return ctx != null ? ctx.userId() : null;
    }

    public static String getUsername() {
        Context ctx = HOLDER.get();
        return ctx != null ? ctx.username() : "system";
    }

    public static UUID getCorrelationId() {
        Context ctx = HOLDER.get();
        return ctx != null ? ctx.correlationId() : UUID.randomUUID();
    }

    public static boolean isSuperAdmin() {
        Context ctx = HOLDER.get();
        return ctx != null && ctx.superAdmin();
    }

    public static void clear() {
        HOLDER.remove();
    }

    public record Context(UUID tenantId, UUID userId, String username, boolean superAdmin, UUID correlationId) {
    }
}
