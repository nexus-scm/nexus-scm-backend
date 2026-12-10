package com.nexus.subscription.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "tenant_subscriptions", schema = "platform")
public class TenantSubscriptionEntity extends BaseTenantEntity {

    @Column(name = "plan_code", nullable = false, length = 40)
    private String planCode;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "ACTIVE";

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "tenant_module_entitlements", schema = "platform", joinColumns = @JoinColumn(name = "subscription_id"))
    @Column(name = "module_code", nullable = false, length = 60)
    private Set<String> enabledModules = new HashSet<>();

    public String getPlanCode() { return planCode; }
    public void setPlanCode(String planCode) { this.planCode = planCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Set<String> getEnabledModules() { return enabledModules; }
    public void setEnabledModules(Set<String> enabledModules) { this.enabledModules = enabledModules; }
}
