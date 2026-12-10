package com.nexus.omnichannel.domain.repository;

import com.nexus.omnichannel.domain.model.StoreFulfillmentTaskEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface StoreFulfillmentTaskRepository extends JpaRepository<StoreFulfillmentTaskEntity, UUID> {
    Page<StoreFulfillmentTaskEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
}
