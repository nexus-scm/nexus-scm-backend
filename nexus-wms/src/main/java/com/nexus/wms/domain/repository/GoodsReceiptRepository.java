package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.GoodsReceiptEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface GoodsReceiptRepository extends JpaRepository<GoodsReceiptEntity, UUID> {
    Page<GoodsReceiptEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Optional<GoodsReceiptEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
