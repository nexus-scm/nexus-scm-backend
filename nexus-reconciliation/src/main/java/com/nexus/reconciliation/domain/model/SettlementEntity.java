package com.nexus.reconciliation.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "settlements", schema = "reconciliation")
public class SettlementEntity extends BaseTenantEntity {

    public enum SettlementType { MARKETPLACE, COD_REMITTANCE, THREE_PL_BILLING }
    public enum Status { PENDING, RECONCILED, DISPUTED, APPROVED }

    @Column(name = "settlement_ref", nullable = false, length = 80)
    private String settlementRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "settlement_type", nullable = false, length = 40)
    private SettlementType settlementType;

    @Column(name = "partner_name", nullable = false, length = 120)
    private String partnerName;

    @Column(name = "gross_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal grossAmount;

    @Column(name = "fee_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal feeAmount = BigDecimal.ZERO;

    @Column(name = "net_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal netAmount;

    @Column(name = "variance_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal varianceAmount = BigDecimal.ZERO;

    @Column(name = "currency", nullable = false, length = 10)
    private String currency = "USD";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private Status status = Status.PENDING;

    @Column(name = "approved_at")
    private Instant approvedAt;

    public String getSettlementRef() { return settlementRef; }
    public void setSettlementRef(String settlementRef) { this.settlementRef = settlementRef; }
    public SettlementType getSettlementType() { return settlementType; }
    public void setSettlementType(SettlementType settlementType) { this.settlementType = settlementType; }
    public String getPartnerName() { return partnerName; }
    public void setPartnerName(String partnerName) { this.partnerName = partnerName; }
    public BigDecimal getGrossAmount() { return grossAmount; }
    public void setGrossAmount(BigDecimal grossAmount) { this.grossAmount = grossAmount; }
    public BigDecimal getFeeAmount() { return feeAmount; }
    public void setFeeAmount(BigDecimal feeAmount) { this.feeAmount = feeAmount; }
    public BigDecimal getNetAmount() { return netAmount; }
    public void setNetAmount(BigDecimal netAmount) { this.netAmount = netAmount; }
    public BigDecimal getVarianceAmount() { return varianceAmount; }
    public void setVarianceAmount(BigDecimal varianceAmount) { this.varianceAmount = varianceAmount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getApprovedAt() { return approvedAt; }
    public void setApprovedAt(Instant approvedAt) { this.approvedAt = approvedAt; }
}
