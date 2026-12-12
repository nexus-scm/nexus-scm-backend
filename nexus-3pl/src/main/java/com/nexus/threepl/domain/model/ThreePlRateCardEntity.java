package com.nexus.threepl.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "three_pl_rate_cards", schema = "reconciliation")
public class ThreePlRateCardEntity extends BaseTenantEntity {

    @Column(name = "client_name", nullable = false, length = 150)
    private String clientName;

    @Column(name = "storage_pallet_day", nullable = false, precision = 10, scale = 2)
    private BigDecimal storagePalletDay = new BigDecimal("1.25");

    @Column(name = "inbound_per_carton", nullable = false, precision = 10, scale = 2)
    private BigDecimal inboundPerCarton = new BigDecimal("0.85");

    @Column(name = "pick_pack_order", nullable = false, precision = 10, scale = 2)
    private BigDecimal pickPackOrder = new BigDecimal("2.10");

    @Column(name = "vas_label", nullable = false, precision = 10, scale = 2)
    private BigDecimal vasLabel = new BigDecimal("0.35");

    @Column(name = "accrued_month", nullable = false, precision = 15, scale = 2)
    private BigDecimal accruedMonth = BigDecimal.ZERO;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "ACTIVE";

    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }
    public BigDecimal getStoragePalletDay() { return storagePalletDay; }
    public void setStoragePalletDay(BigDecimal storagePalletDay) { this.storagePalletDay = storagePalletDay; }
    public BigDecimal getInboundPerCarton() { return inboundPerCarton; }
    public void setInboundPerCarton(BigDecimal inboundPerCarton) { this.inboundPerCarton = inboundPerCarton; }
    public BigDecimal getPickPackOrder() { return pickPackOrder; }
    public void setPickPackOrder(BigDecimal pickPackOrder) { this.pickPackOrder = pickPackOrder; }
    public BigDecimal getVasLabel() { return vasLabel; }
    public void setVasLabel(BigDecimal vasLabel) { this.vasLabel = vasLabel; }
    public BigDecimal getAccruedMonth() { return accruedMonth; }
    public void setAccruedMonth(BigDecimal accruedMonth) { this.accruedMonth = accruedMonth; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
