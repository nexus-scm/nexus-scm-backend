package com.nexus.threepl.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "three_pl_clients", schema = "reconciliation")
public class ThreePlClientEntity extends BaseTenantEntity {

    @Column(name = "client_code", nullable = false, length = 60)
    private String clientCode;

    @Column(name = "client_name", nullable = false, length = 150)
    private String clientName;

    @Column(name = "storage_rate_per_pallet", nullable = false, precision = 10, scale = 2)
    private BigDecimal storageRatePerPallet = new BigDecimal("30.00");

    @Column(name = "pick_pack_rate_per_order", nullable = false, precision = 10, scale = 2)
    private BigDecimal pickPackRatePerOrder = new BigDecimal("2.00");

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public String getClientCode() { return clientCode; }
    public void setClientCode(String clientCode) { this.clientCode = clientCode; }
    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }
    public BigDecimal getStorageRatePerPallet() { return storageRatePerPallet; }
    public void setStorageRatePerPallet(BigDecimal storageRatePerPallet) { this.storageRatePerPallet = storageRatePerPallet; }
    public BigDecimal getPickPackRatePerOrder() { return pickPackRatePerOrder; }
    public void setPickPackRatePerOrder(BigDecimal pickPackRatePerOrder) { this.pickPackRatePerOrder = pickPackRatePerOrder; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
