package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "cross_dock_tasks", schema = "wms")
public class CrossDockTaskEntity extends BaseTenantEntity {

    @Column(name = "asn_number", nullable = false, length = 60)
    private String asnNumber;

    @Column(name = "inbound_door", nullable = false, length = 40)
    private String inboundDoor;

    @Column(name = "outbound_wave", nullable = false, length = 60)
    private String outboundWave;

    @Column(name = "outbound_door", nullable = false, length = 40)
    private String outboundDoor;

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "status", nullable = false, length = 40)
    private String status = "READY_FOR_TRANSFER";

    public String getAsnNumber() { return asnNumber; }
    public void setAsnNumber(String asnNumber) { this.asnNumber = asnNumber; }
    public String getInboundDoor() { return inboundDoor; }
    public void setInboundDoor(String inboundDoor) { this.inboundDoor = inboundDoor; }
    public String getOutboundWave() { return outboundWave; }
    public void setOutboundWave(String outboundWave) { this.outboundWave = outboundWave; }
    public String getOutboundDoor() { return outboundDoor; }
    public void setOutboundDoor(String outboundDoor) { this.outboundDoor = outboundDoor; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = quantity; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
