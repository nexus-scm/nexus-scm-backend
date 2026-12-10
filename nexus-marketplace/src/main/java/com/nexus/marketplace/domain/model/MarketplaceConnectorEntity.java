package com.nexus.marketplace.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "connectors", schema = "marketplace")
public class MarketplaceConnectorEntity extends BaseTenantEntity {

    @Column(name = "channel_code", nullable = false, length = 60)
    private String channelCode;

    @Column(name = "store_name", nullable = false, length = 150)
    private String storeName;

    @Column(name = "sync_inventory", nullable = false)
    private boolean syncInventory = true;

    @Column(name = "sync_orders", nullable = false)
    private boolean syncOrders = true;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "ACTIVE";

    public String getChannelCode() { return channelCode; }
    public void setChannelCode(String channelCode) { this.channelCode = channelCode; }
    public String getStoreName() { return storeName; }
    public void setStoreName(String storeName) { this.storeName = storeName; }
    public boolean isSyncInventory() { return syncInventory; }
    public void setSyncInventory(boolean syncInventory) { this.syncInventory = syncInventory; }
    public boolean isSyncOrders() { return syncOrders; }
    public void setSyncOrders(boolean syncOrders) { this.syncOrders = syncOrders; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
