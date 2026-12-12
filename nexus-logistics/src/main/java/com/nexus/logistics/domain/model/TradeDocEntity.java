package com.nexus.logistics.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "trade_docs", schema = "logistics")
public class TradeDocEntity extends BaseTenantEntity {

    @Column(name = "shipment_ref", nullable = false, length = 120)
    private String shipmentRef;

    @Column(name = "trade_lane", nullable = false, length = 100)
    private String tradeLane;

    @Column(name = "hs_code", nullable = false, length = 40)
    private String hsCode;

    @Column(name = "declared_value", nullable = false, precision = 15, scale = 2)
    private BigDecimal declaredValue;

    @Column(name = "ewaybill_number", nullable = false, length = 80)
    private String ewaybillNumber = "PENDING";

    @Column(name = "status", nullable = false, length = 40)
    private String status = "PENDING_EWAYBILL";

    public String getShipmentRef() { return shipmentRef; }
    public void setShipmentRef(String shipmentRef) { this.shipmentRef = shipmentRef; }
    public String getTradeLane() { return tradeLane; }
    public void setTradeLane(String tradeLane) { this.tradeLane = tradeLane; }
    public String getHsCode() { return hsCode; }
    public void setHsCode(String hsCode) { this.hsCode = hsCode; }
    public BigDecimal getDeclaredValue() { return declaredValue; }
    public void setDeclaredValue(BigDecimal declaredValue) { this.declaredValue = declaredValue; }
    public String getEwaybillNumber() { return ewaybillNumber; }
    public void setEwaybillNumber(String ewaybillNumber) { this.ewaybillNumber = ewaybillNumber; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
