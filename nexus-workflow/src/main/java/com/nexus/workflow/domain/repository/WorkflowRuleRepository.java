package com.nexus.workflow.domain.repository;

import com.nexus.workflow.domain.model.WorkflowRuleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowRuleRepository extends JpaRepository<WorkflowRuleEntity, UUID> {
    List<WorkflowRuleEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<WorkflowRuleEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
