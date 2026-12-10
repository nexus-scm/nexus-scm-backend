package com.nexus.pim.domain.repository;

import com.nexus.pim.domain.model.CatalogListingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CatalogListingRepository extends JpaRepository<CatalogListingEntity, UUID> {
    List<CatalogListingEntity> findByTenantIdAndProductId(UUID tenantId, UUID productId);
}
