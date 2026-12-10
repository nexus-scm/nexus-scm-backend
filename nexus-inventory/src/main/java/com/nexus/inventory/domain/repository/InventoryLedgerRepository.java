package com.nexus.inventory.domain.repository;

import com.nexus.inventory.domain.model.InventoryLedgerEntryEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface InventoryLedgerRepository extends JpaRepository<InventoryLedgerEntryEntity, UUID> {
    Page<InventoryLedgerEntryEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
}
