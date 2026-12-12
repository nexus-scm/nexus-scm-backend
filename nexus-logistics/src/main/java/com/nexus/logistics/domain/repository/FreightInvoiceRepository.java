package com.nexus.logistics.domain.repository;

import com.nexus.logistics.domain.model.FreightInvoiceEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FreightInvoiceRepository extends JpaRepository<FreightInvoiceEntity, UUID> {
    List<FreightInvoiceEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<FreightInvoiceEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
