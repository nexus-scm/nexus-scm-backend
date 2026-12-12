package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "scan_devices", schema = "wms")
public class ScanDeviceEntity extends BaseTenantEntity {

    @Column(name = "device_code", nullable = false, length = 60)
    private String deviceCode;

    @Column(name = "model", nullable = false, length = 120)
    private String model;

    @Column(name = "category", nullable = false, length = 100)
    private String category = "Rugged 2D Handheld";

    @Column(name = "warehouse_code", nullable = false, length = 60)
    private String warehouseCode = "WH-NJ-01";

    @Column(name = "auto_enter", nullable = false)
    private boolean autoEnter = true;

    @Column(name = "beep_volume", nullable = false, length = 20)
    private String beepVolume = "High";

    @Column(name = "status", nullable = false, length = 30)
    private String status = "ONLINE";

    public String getDeviceCode() { return deviceCode; }
    public void setDeviceCode(String deviceCode) { this.deviceCode = deviceCode; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getWarehouseCode() { return warehouseCode; }
    public void setWarehouseCode(String warehouseCode) { this.warehouseCode = warehouseCode; }
    public boolean isAutoEnter() { return autoEnter; }
    public void setAutoEnter(boolean autoEnter) { this.autoEnter = autoEnter; }
    public String getBeepVolume() { return beepVolume; }
    public void setBeepVolume(String beepVolume) { this.beepVolume = beepVolume; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
