package com.nexus.procurement.domain.repository;

import com.nexus.procurement.domain.model.SupplierEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SupplierRepository extends JpaRepository<SupplierEntity, UUID> {
    Page<SupplierEntity> findByTenantIdOrderByNameAsc(UUID tenantId, Pageable pageable);
    Optional<SupplierEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndCodeIgnoreCase(UUID tenantId, String code);
}
