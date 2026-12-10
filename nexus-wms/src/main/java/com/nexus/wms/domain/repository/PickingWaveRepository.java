package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.PickingWaveEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PickingWaveRepository extends JpaRepository<PickingWaveEntity, UUID> {
    Page<PickingWaveEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Optional<PickingWaveEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
