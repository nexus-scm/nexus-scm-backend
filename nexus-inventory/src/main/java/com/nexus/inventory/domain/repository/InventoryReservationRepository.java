package com.nexus.inventory.domain.repository;

import com.nexus.inventory.domain.model.InventoryReservationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InventoryReservationRepository extends JpaRepository<InventoryReservationEntity, UUID> {
    List<InventoryReservationEntity> findByTenantIdAndOrderIdAndStatus(
            UUID tenantId, UUID orderId, InventoryReservationEntity.Status status);
}
