package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.ScanDeviceEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScanDeviceRepository extends JpaRepository<ScanDeviceEntity, UUID> {
    List<ScanDeviceEntity> findByTenantIdOrderByDeviceCodeAsc(UUID tenantId);
    Optional<ScanDeviceEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
