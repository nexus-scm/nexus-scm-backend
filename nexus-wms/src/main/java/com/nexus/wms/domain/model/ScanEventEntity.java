package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "scan_events", schema = "wms")
public class ScanEventEntity extends BaseTenantEntity {

    @Column(name = "barcode", nullable = false, length = 120)
    private String barcode;

    @Column(name = "workflow_mode", nullable = false, length = 40)
    private String workflowMode;

    @Column(name = "sku", length = 80)
    private String sku;

    @Column(name = "location_code", length = 80)
    private String locationCode;

    @Column(name = "device_code", length = 60)
    private String deviceCode;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "VERIFIED";

    public String getBarcode() { return barcode; }
    public void setBarcode(String barcode) { this.barcode = barcode; }
    public String getWorkflowMode() { return workflowMode; }
    public void setWorkflowMode(String workflowMode) { this.workflowMode = workflowMode; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getLocationCode() { return locationCode; }
    public void setLocationCode(String locationCode) { this.locationCode = locationCode; }
    public String getDeviceCode() { return deviceCode; }
    public void setDeviceCode(String deviceCode) { this.deviceCode = deviceCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
