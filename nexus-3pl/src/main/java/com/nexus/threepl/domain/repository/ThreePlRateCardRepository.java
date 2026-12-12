package com.nexus.threepl.domain.repository;

import com.nexus.threepl.domain.model.ThreePlRateCardEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ThreePlRateCardRepository extends JpaRepository<ThreePlRateCardEntity, UUID> {
    List<ThreePlRateCardEntity> findByTenantIdOrderByClientNameAsc(UUID tenantId);
}
