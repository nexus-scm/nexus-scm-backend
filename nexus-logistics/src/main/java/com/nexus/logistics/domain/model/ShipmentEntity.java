package com.nexus.logistics.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "shipments", schema = "logistics")
public class ShipmentEntity extends BaseTenantEntity {

    public enum Status { CREATED, MANIFESTED, IN_TRANSIT, DELIVERED, NDR_EXCEPTION, RTO }

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "carrier_id", nullable = false)
    private UUID carrierId;

    @Column(name = "awb_number", nullable = false, length = 80)
    private String awbNumber;

    @Column(name = "manifest_number", length = 80)
    private String manifestNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private Status status = Status.CREATED;

    @Column(name = "ndr_reason", length = 255)
    private String ndrReason;

    @Column(name = "reverse_pickup", nullable = false)
    private boolean reversePickup = false;

    public UUID getOrderId() { return orderId; }
    public void setOrderId(UUID orderId) { this.orderId = orderId; }
    public UUID getCarrierId() { return carrierId; }
    public void setCarrierId(UUID carrierId) { this.carrierId = carrierId; }
    public String getAwbNumber() { return awbNumber; }
    public void setAwbNumber(String awbNumber) { this.awbNumber = awbNumber; }
    public String getManifestNumber() { return manifestNumber; }
    public void setManifestNumber(String manifestNumber) { this.manifestNumber = manifestNumber; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public String getNdrReason() { return ndrReason; }
    public void setNdrReason(String ndrReason) { this.ndrReason = ndrReason; }
    public boolean isReversePickup() { return reversePickup; }
    public void setReversePickup(boolean reversePickup) { this.reversePickup = reversePickup; }
}
