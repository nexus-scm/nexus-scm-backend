package com.nexus.organization.domain.repository;

import com.nexus.organization.domain.model.LocationEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface LocationRepository extends JpaRepository<LocationEntity, UUID> {
    Page<LocationEntity> findByTenantIdAndFacilityIdOrderByBinCodeAsc(UUID tenantId, UUID facilityId, Pageable pageable);
    boolean existsByTenantIdAndFacilityIdAndBinCodeIgnoreCase(UUID tenantId, UUID facilityId, String binCode);
}
