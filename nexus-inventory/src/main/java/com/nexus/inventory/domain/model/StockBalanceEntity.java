package com.nexus.inventory.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "stock_balances", schema = "inventory")
public class StockBalanceEntity extends BaseTenantEntity {

    @Column(name = "sku_id", nullable = false)
    private UUID skuId;

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "lot_number", length = 80)
    private String lotNumber;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    @Column(name = "on_hand_quantity", nullable = false, precision = 18, scale = 4)
    private BigDecimal onHandQuantity = BigDecimal.ZERO;

    @Column(name = "reserved_quantity", nullable = false, precision = 18, scale = 4)
    private BigDecimal reservedQuantity = BigDecimal.ZERO;

    @Column(name = "reorder_point", nullable = false, precision = 18, scale = 4)
    private BigDecimal reorderPoint = new BigDecimal("10");

    public BigDecimal getAvailableQuantity() {
        BigDecimal avail = onHandQuantity.subtract(reservedQuantity);
        return avail.compareTo(BigDecimal.ZERO) > 0 ? avail : BigDecimal.ZERO;
    }

    public UUID getSkuId() { return skuId; }
    public void setSkuId(UUID skuId) { this.skuId = skuId; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public UUID getLocationId() { return locationId; }
    public void setLocationId(UUID locationId) { this.locationId = locationId; }
    public String getLotNumber() { return lotNumber; }
    public void setLotNumber(String lotNumber) { this.lotNumber = lotNumber; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public void setExpiryDate(LocalDate expiryDate) { this.expiryDate = expiryDate; }
    public BigDecimal getOnHandQuantity() { return onHandQuantity; }
    public void setOnHandQuantity(BigDecimal onHandQuantity) { this.onHandQuantity = onHandQuantity; }
    public BigDecimal getReservedQuantity() { return reservedQuantity; }
    public void setReservedQuantity(BigDecimal reservedQuantity) { this.reservedQuantity = reservedQuantity; }
    public BigDecimal getReorderPoint() { return reorderPoint; }
    public void setReorderPoint(BigDecimal reorderPoint) { this.reorderPoint = reorderPoint; }
}
