package com.nexus.shared.tenant;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Sets PostgreSQL session-local app.tenant_id so Row-Level Security (RLS) policies enforce tenant isolation.
 */
@Component
public class TenantRlsHelper {

    public void bindTransactionTenant(EntityManager em, UUID tenantId) {
        String value = tenantId != null ? tenantId.toString() : "";
        em.createNativeQuery("SELECT set_config('app.tenant_id', :tid, true)")
                .setParameter("tid", value)
                .getSingleResult();
    }
}
