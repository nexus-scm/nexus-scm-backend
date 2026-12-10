package com.nexus.logistics.domain.repository;

import com.nexus.logistics.domain.model.CarrierEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CarrierRepository extends JpaRepository<CarrierEntity, UUID> {
    List<CarrierEntity> findByTenantIdOrderByNameAsc(UUID tenantId);
    boolean existsByTenantIdAndCodeIgnoreCase(UUID tenantId, String code);
}
