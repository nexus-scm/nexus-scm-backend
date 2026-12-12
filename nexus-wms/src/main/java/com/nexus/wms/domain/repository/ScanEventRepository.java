package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.ScanEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ScanEventRepository extends JpaRepository<ScanEventEntity, UUID> {
    List<ScanEventEntity> findTop50ByTenantIdOrderByCreatedAtDesc(UUID tenantId);
}
