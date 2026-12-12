package com.nexus.wms.domain.repository;

import com.nexus.wms.domain.model.YardDockAppointmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface YardDockAppointmentRepository extends JpaRepository<YardDockAppointmentEntity, UUID> {
    List<YardDockAppointmentEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<YardDockAppointmentEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
