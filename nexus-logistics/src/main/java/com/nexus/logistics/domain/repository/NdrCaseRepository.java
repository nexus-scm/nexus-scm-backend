package com.nexus.logistics.domain.repository;

import com.nexus.logistics.domain.model.NdrCaseEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NdrCaseRepository extends JpaRepository<NdrCaseEntity, UUID> {
    List<NdrCaseEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<NdrCaseEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
