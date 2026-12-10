package com.nexus.oms.domain.repository;

import com.nexus.oms.domain.model.ReturnRequestEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ReturnRequestRepository extends JpaRepository<ReturnRequestEntity, UUID> {
    Page<ReturnRequestEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    Optional<ReturnRequestEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
