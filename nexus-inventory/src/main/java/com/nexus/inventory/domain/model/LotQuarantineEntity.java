package com.nexus.inventory.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "lot_quarantines", schema = "inventory")
public class LotQuarantineEntity extends BaseTenantEntity {

    @Column(name = "lot_number", nullable = false, length = 80)
    private String lotNumber;

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "reason", length = 255)
    private String reason;

    @Column(name = "quarantined", nullable = false)
    private boolean quarantined = true;

    public String getLotNumber() { return lotNumber; }
    public void setLotNumber(String lotNumber) { this.lotNumber = lotNumber; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public boolean isQuarantined() { return quarantined; }
    public void setQuarantined(boolean quarantined) { this.quarantined = quarantined; }
}
