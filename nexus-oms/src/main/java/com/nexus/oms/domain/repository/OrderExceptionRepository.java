package com.nexus.oms.domain.repository;

import com.nexus.oms.domain.model.OrderExceptionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderExceptionRepository extends JpaRepository<OrderExceptionEntity, UUID> {
    List<OrderExceptionEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<OrderExceptionEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
