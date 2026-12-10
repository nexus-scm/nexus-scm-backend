package com.nexus.organization.domain.repository;

import com.nexus.organization.domain.model.FacilityEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface FacilityRepository extends JpaRepository<FacilityEntity, UUID> {
    Page<FacilityEntity> findByTenantIdOrderByNameAsc(UUID tenantId, Pageable pageable);
    Optional<FacilityEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndCodeIgnoreCase(UUID tenantId, String code);
}
