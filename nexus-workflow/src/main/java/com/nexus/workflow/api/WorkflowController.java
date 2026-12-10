package com.nexus.workflow.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.workflow.domain.model.WorkflowRuleEntity;
import com.nexus.workflow.domain.repository.WorkflowRuleRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowController {

    private final WorkflowRuleRepository repository;

    public WorkflowController(WorkflowRuleRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<List<WorkflowRuleEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<WorkflowRuleEntity> create(@Valid @RequestBody CreateWorkflowRequest request) {
        WorkflowRuleEntity rule = new WorkflowRuleEntity();
        rule.setTenantId(TenantContext.requireTenantId());
        rule.setName(request.name().trim());
        rule.setTriggerEvent(request.triggerEvent().trim().toUpperCase());
        rule.setConditionExpr(request.conditionExpr());
        rule.setActionType(request.actionType().trim().toUpperCase());
        rule.setApprovalStage(request.approvalStage());
        return ApiResponse.ok(repository.save(rule));
    }

    @PostMapping("/{id}/execute")
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<WorkflowRuleEntity> execute(@PathVariable UUID id) {
        WorkflowRuleEntity rule = repository.findByIdAndTenantId(id, TenantContext.requireTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowRule", id));
        rule.setExecutionCount(rule.getExecutionCount() + 1);
        return ApiResponse.ok(repository.save(rule));
    }

    public record CreateWorkflowRequest(@NotBlank String name, @NotBlank String triggerEvent, String conditionExpr,
                                        @NotBlank String actionType, String approvalStage) {}
}
