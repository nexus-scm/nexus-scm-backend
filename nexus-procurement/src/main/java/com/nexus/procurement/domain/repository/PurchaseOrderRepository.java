package com.nexus.procurement.domain.repository;

import com.nexus.procurement.domain.model.PurchaseOrderEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrderEntity, UUID> {
    Page<PurchaseOrderEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Optional<PurchaseOrderEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
