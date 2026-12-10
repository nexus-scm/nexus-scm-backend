package com.nexus.threepl.domain.repository;

import com.nexus.threepl.domain.model.ThreePlClientEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ThreePlClientRepository extends JpaRepository<ThreePlClientEntity, UUID> {
    List<ThreePlClientEntity> findByTenantIdOrderByClientNameAsc(UUID tenantId);
}
