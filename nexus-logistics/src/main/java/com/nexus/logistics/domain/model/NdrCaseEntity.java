package com.nexus.logistics.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "ndr_cases", schema = "logistics")
public class NdrCaseEntity extends BaseTenantEntity {

    @Column(name = "awb_number", nullable = false, length = 80)
    private String awbNumber;

    @Column(name = "order_number", nullable = false, length = 60)
    private String orderNumber;

    @Column(name = "carrier", nullable = false, length = 100)
    private String carrier;

    @Column(name = "reason", nullable = false, length = 255)
    private String reason;

    @Column(name = "attempts", nullable = false)
    private int attempts = 1;

    @Column(name = "customer_phone", length = 40)
    private String customerPhone;

    @Column(name = "status", nullable = false, length = 40)
    private String status = "NDR_OPEN";

    public String getAwbNumber() { return awbNumber; }
    public void setAwbNumber(String awbNumber) { this.awbNumber = awbNumber; }
    public String getOrderNumber() { return orderNumber; }
    public void setOrderNumber(String orderNumber) { this.orderNumber = orderNumber; }
    public String getCarrier() { return carrier; }
    public void setCarrier(String carrier) { this.carrier = carrier; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public String getCustomerPhone() { return customerPhone; }
    public void setCustomerPhone(String customerPhone) { this.customerPhone = customerPhone; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
