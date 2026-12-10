package com.nexus.inventory.domain.repository;

import com.nexus.inventory.domain.model.InventoryTransferEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface InventoryTransferRepository extends JpaRepository<InventoryTransferEntity, UUID> {
    Page<InventoryTransferEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
}
