package com.nexus.tms.domain.repository;

import com.nexus.tms.domain.model.FreightLoadEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface FreightLoadRepository extends JpaRepository<FreightLoadEntity, UUID> {
    Page<FreightLoadEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
}
