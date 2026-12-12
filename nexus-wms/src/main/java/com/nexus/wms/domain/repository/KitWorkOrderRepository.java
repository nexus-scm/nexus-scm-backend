package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.KitWorkOrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface KitWorkOrderRepository extends JpaRepository<KitWorkOrderEntity, UUID> {
    List<KitWorkOrderEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<KitWorkOrderEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
