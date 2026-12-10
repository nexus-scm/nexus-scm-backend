package com.nexus.workflow.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "rules", schema = "workflow")
public class WorkflowRuleEntity extends BaseTenantEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "trigger_event", nullable = false, length = 80)
    private String triggerEvent;

    @Column(name = "condition_expr", length = 500)
    private String conditionExpr;

    @Column(name = "action_type", nullable = false, length = 80)
    private String actionType;

    @Column(name = "approval_stage", length = 80)
    private String approvalStage;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "execution_count", nullable = false)
    private long executionCount = 0;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTriggerEvent() { return triggerEvent; }
    public void setTriggerEvent(String triggerEvent) { this.triggerEvent = triggerEvent; }
    public String getConditionExpr() { return conditionExpr; }
    public void setConditionExpr(String conditionExpr) { this.conditionExpr = conditionExpr; }
    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }
    public String getApprovalStage() { return approvalStage; }
    public void setApprovalStage(String approvalStage) { this.approvalStage = approvalStage; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public long getExecutionCount() { return executionCount; }
    public void setExecutionCount(long executionCount) { this.executionCount = executionCount; }
}
