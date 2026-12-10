package com.nexus.tenant.domain.repository;

import com.nexus.tenant.domain.model.TenantEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TenantRepository extends JpaRepository<TenantEntity, UUID> {
    boolean existsByCodeIgnoreCase(String code);
    Page<TenantEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
