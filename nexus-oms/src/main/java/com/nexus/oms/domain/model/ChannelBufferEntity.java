package com.nexus.oms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "channel_buffers", schema = "oms")
public class ChannelBufferEntity extends BaseTenantEntity {

    @Column(name = "channel_name", nullable = false, length = 100)
    private String channelName;

    @Column(name = "allocation_pct", nullable = false)
    private int allocationPct = 30;

    @Column(name = "safety_buffer_units", nullable = false)
    private int safetyBufferUnits = 10;

    @Column(name = "max_daily_cap", nullable = false)
    private int maxDailyCap = 300;

    public String getChannelName() { return channelName; }
    public void setChannelName(String channelName) { this.channelName = channelName; }
    public int getAllocationPct() { return allocationPct; }
    public void setAllocationPct(int allocationPct) { this.allocationPct = allocationPct; }
    public int getSafetyBufferUnits() { return safetyBufferUnits; }
    public void setSafetyBufferUnits(int safetyBufferUnits) { this.safetyBufferUnits = safetyBufferUnits; }
    public int getMaxDailyCap() { return maxDailyCap; }
    public void setMaxDailyCap(int maxDailyCap) { this.maxDailyCap = maxDailyCap; }
}
