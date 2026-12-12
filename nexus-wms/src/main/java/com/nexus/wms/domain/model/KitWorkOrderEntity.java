package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "kit_work_orders", schema = "wms")
public class KitWorkOrderEntity extends BaseTenantEntity {

    @Column(name = "work_order_no", nullable = false, length = 60)
    private String workOrderNo;

    @Column(name = "kit_sku", nullable = false, length = 80)
    private String kitSku;

    @Column(name = "components_desc", nullable = false, length = 255)
    private String componentsDesc;

    @Column(name = "target_qty", nullable = false)
    private int targetQty;

    @Column(name = "completed_qty", nullable = false)
    private int completedQty = 0;

    @Column(name = "vas_type", nullable = false, length = 120)
    private String vasType;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "IN_PROGRESS";

    public String getWorkOrderNo() { return workOrderNo; }
    public void setWorkOrderNo(String workOrderNo) { this.workOrderNo = workOrderNo; }
    public String getKitSku() { return kitSku; }
    public void setKitSku(String kitSku) { this.kitSku = kitSku; }
    public String getComponentsDesc() { return componentsDesc; }
    public void setComponentsDesc(String componentsDesc) { this.componentsDesc = componentsDesc; }
    public int getTargetQty() { return targetQty; }
    public void setTargetQty(int targetQty) { this.targetQty = targetQty; }
    public int getCompletedQty() { return completedQty; }
    public void setCompletedQty(int completedQty) { this.completedQty = completedQty; }
    public String getVasType() { return vasType; }
    public void setVasType(String vasType) { this.vasType = vasType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
