package com.nexus.subscription.domain.model;

import com.nexus.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "subscription_plans", schema = "platform")
public class SubscriptionPlanEntity extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 40)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "monthly_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal monthlyPrice;

    @Column(name = "monthly_order_quota", nullable = false)
    private int monthlyOrderQuota;

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public BigDecimal getMonthlyPrice() { return monthlyPrice; }
    public void setMonthlyPrice(BigDecimal monthlyPrice) { this.monthlyPrice = monthlyPrice; }
    public int getMonthlyOrderQuota() { return monthlyOrderQuota; }
    public void setMonthlyOrderQuota(int monthlyOrderQuota) { this.monthlyOrderQuota = monthlyOrderQuota; }
}
