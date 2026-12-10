package com.nexus.marketplace.domain.repository;

import com.nexus.marketplace.domain.model.MarketplaceConnectorEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MarketplaceConnectorRepository extends JpaRepository<MarketplaceConnectorEntity, UUID> {
    List<MarketplaceConnectorEntity> findByTenantIdOrderByStoreNameAsc(UUID tenantId);
}
