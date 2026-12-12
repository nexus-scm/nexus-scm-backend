package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.CrossDockTaskEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CrossDockTaskRepository extends JpaRepository<CrossDockTaskEntity, UUID> {
    List<CrossDockTaskEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<CrossDockTaskEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
