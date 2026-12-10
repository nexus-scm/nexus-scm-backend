package com.nexus.logistics.domain.repository;

import com.nexus.logistics.domain.model.ShipmentEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ShipmentRepository extends JpaRepository<ShipmentEntity, UUID> {
    Page<ShipmentEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Optional<ShipmentEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
