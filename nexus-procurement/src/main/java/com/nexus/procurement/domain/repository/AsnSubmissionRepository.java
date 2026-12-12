package com.nexus.procurement.domain.repository;

import com.nexus.procurement.domain.model.AsnSubmissionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AsnSubmissionRepository extends JpaRepository<AsnSubmissionEntity, UUID> {
    List<AsnSubmissionEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
}
