package com.nexus.audit.domain.repository;

import com.nexus.audit.domain.model.AuditEventEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEventEntity, UUID> {
    Page<AuditEventEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Page<AuditEventEntity> findByTenantIdAndCategoryOrderByCreatedAtDesc(UUID tenantId, String category, Pageable pageable);
}
