package com.nexus.logistics.domain.repository;

import com.nexus.logistics.domain.model.TradeDocEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradeDocRepository extends JpaRepository<TradeDocEntity, UUID> {
    List<TradeDocEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<TradeDocEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
