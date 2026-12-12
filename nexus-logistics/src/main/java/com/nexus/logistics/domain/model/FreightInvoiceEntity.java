package com.nexus.logistics.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "freight_invoices", schema = "logistics")
public class FreightInvoiceEntity extends BaseTenantEntity {

    @Column(name = "invoice_bol", nullable = false, length = 100)
    private String invoiceBol;

    @Column(name = "carrier_lane", nullable = false, length = 150)
    private String carrierLane;

    @Column(name = "quoted_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal quotedAmount;

    @Column(name = "billed_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal billedAmount;

    @Column(name = "audit_status", nullable = false, length = 40)
    private String auditStatus = "VARIANCE_DETECTED";

    public String getInvoiceBol() { return invoiceBol; }
    public void setInvoiceBol(String invoiceBol) { this.invoiceBol = invoiceBol; }
    public String getCarrierLane() { return carrierLane; }
    public void setCarrierLane(String carrierLane) { this.carrierLane = carrierLane; }
    public BigDecimal getQuotedAmount() { return quotedAmount; }
    public void setQuotedAmount(BigDecimal quotedAmount) { this.quotedAmount = quotedAmount; }
    public BigDecimal getBilledAmount() { return billedAmount; }
    public void setBilledAmount(BigDecimal billedAmount) { this.billedAmount = billedAmount; }
    public String getAuditStatus() { return auditStatus; }
    public void setAuditStatus(String auditStatus) { this.auditStatus = auditStatus; }
}
