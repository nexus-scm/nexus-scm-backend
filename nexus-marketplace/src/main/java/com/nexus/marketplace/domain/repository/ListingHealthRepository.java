package com.nexus.marketplace.domain.repository;

import com.nexus.marketplace.domain.model.ListingHealthEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ListingHealthRepository extends JpaRepository<ListingHealthEntity, UUID> {
    List<ListingHealthEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<ListingHealthEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
