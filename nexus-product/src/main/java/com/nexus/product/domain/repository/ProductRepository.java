package com.nexus.product.domain.repository;

import com.nexus.product.domain.model.ProductEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<ProductEntity, UUID> {
    Page<ProductEntity> findByTenantIdOrderByNameAsc(UUID tenantId, Pageable pageable);
    Optional<ProductEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndSkuIgnoreCase(UUID tenantId, String sku);
}
