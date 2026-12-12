package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "replenishment_tasks", schema = "wms")
public class ReplenishmentTaskEntity extends BaseTenantEntity {

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "product_name", nullable = false, length = 180)
    private String productName;

    @Column(name = "from_bin", nullable = false, length = 60)
    private String fromBin;

    @Column(name = "to_bin", nullable = false, length = 60)
    private String toBin;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "min_threshold", nullable = false)
    private int minThreshold;

    @Column(name = "priority", nullable = false, length = 30)
    private String priority = "HIGH";

    @Column(name = "status", nullable = false, length = 30)
    private String status = "QUEUED";

    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getFromBin() { return fromBin; }
    public void setFromBin(String fromBin) { this.fromBin = fromBin; }
    public String getToBin() { return toBin; }
    public void setToBin(String toBin) { this.toBin = toBin; }
    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = quantity; }
    public int getMinThreshold() { return minThreshold; }
    public void setMinThreshold(int minThreshold) { this.minThreshold = minThreshold; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
