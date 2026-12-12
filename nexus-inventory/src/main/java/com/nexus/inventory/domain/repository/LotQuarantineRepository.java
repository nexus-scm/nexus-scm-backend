package com.nexus.inventory.domain.repository;

import com.nexus.inventory.domain.model.LotQuarantineEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LotQuarantineRepository extends JpaRepository<LotQuarantineEntity, UUID> {
    List<LotQuarantineEntity> findByTenantIdAndLotNumberIgnoreCase(UUID tenantId, String lotNumber);
}
