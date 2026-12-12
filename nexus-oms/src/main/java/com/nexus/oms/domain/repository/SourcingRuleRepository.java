package com.nexus.oms.domain.repository;

import com.nexus.oms.domain.model.SourcingRuleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SourcingRuleRepository extends JpaRepository<SourcingRuleEntity, UUID> {
    List<SourcingRuleEntity> findByTenantIdOrderByPriorityAsc(UUID tenantId);
    Optional<SourcingRuleEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
