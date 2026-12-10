package com.nexus.oms.domain.repository;

import com.nexus.oms.domain.model.SalesOrderEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SalesOrderRepository extends JpaRepository<SalesOrderEntity, UUID> {
    Page<SalesOrderEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Page<SalesOrderEntity> findByTenantIdAndStatusOrderByCreatedAtDesc(UUID tenantId, SalesOrderEntity.Status status, Pageable pageable);
    Optional<SalesOrderEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndChannelIgnoreCaseAndExternalOrderId(UUID tenantId, String channel, String externalOrderId);
}
