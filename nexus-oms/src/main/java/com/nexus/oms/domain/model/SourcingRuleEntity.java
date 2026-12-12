package com.nexus.oms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "sourcing_rules", schema = "oms")
public class SourcingRuleEntity extends BaseTenantEntity {

    @Column(name = "priority", nullable = false)
    private int priority = 1;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "scope", nullable = false, length = 200)
    private String scope;

    @Column(name = "split_policy", nullable = false, length = 120)
    private String splitPolicy = "Max 2 Splits · 5% Buffer";

    @Column(name = "safety_buffer_pct", nullable = false)
    private int safetyBufferPct = 5;

    @Column(name = "max_split_shipments", nullable = false)
    private int maxSplitShipments = 2;

    @Column(name = "cost_weight", nullable = false)
    private int costWeight = 50;

    @Column(name = "sla_weight", nullable = false)
    private int slaWeight = 50;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getSplitPolicy() { return splitPolicy; }
    public void setSplitPolicy(String splitPolicy) { this.splitPolicy = splitPolicy; }
    public int getSafetyBufferPct() { return safetyBufferPct; }
    public void setSafetyBufferPct(int safetyBufferPct) { this.safetyBufferPct = safetyBufferPct; }
    public int getMaxSplitShipments() { return maxSplitShipments; }
    public void setMaxSplitShipments(int maxSplitShipments) { this.maxSplitShipments = maxSplitShipments; }
    public int getCostWeight() { return costWeight; }
    public void setCostWeight(int costWeight) { this.costWeight = costWeight; }
    public int getSlaWeight() { return slaWeight; }
    public void setSlaWeight(int slaWeight) { this.slaWeight = slaWeight; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
