package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "goods_receipts", schema = "wms")
public class GoodsReceiptEntity extends BaseTenantEntity {

    public enum Status { RECEIVED, QC_PASSED, PUTAWAY_COMPLETED }

    @Column(name = "grn_number", nullable = false, length = 60)
    private String grnNumber;

    @Column(name = "po_number", length = 60)
    private String poNumber;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "received_qty", nullable = false, precision = 18, scale = 4)
    private BigDecimal receivedQty;

    @Column(name = "putaway_bin", length = 60)
    private String putawayBin;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private Status status = Status.RECEIVED;

    public String getGrnNumber() { return grnNumber; }
    public void setGrnNumber(String grnNumber) { this.grnNumber = grnNumber; }
    public String getPoNumber() { return poNumber; }
    public void setPoNumber(String poNumber) { this.poNumber = poNumber; }
    public UUID getFacilityId() { return facilityId; }
    public void setFacilityId(UUID facilityId) { this.facilityId = facilityId; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public BigDecimal getReceivedQty() { return receivedQty; }
    public void setReceivedQty(BigDecimal receivedQty) { this.receivedQty = receivedQty; }
    public String getPutawayBin() { return putawayBin; }
    public void setPutawayBin(String putawayBin) { this.putawayBin = putawayBin; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
}
