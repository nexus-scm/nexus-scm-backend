package com.nexus.marketplace.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "listing_health", schema = "marketplace")
public class ListingHealthEntity extends BaseTenantEntity {

    @Column(name = "sku", nullable = false, length = 80)
    private String sku;

    @Column(name = "channel", nullable = false, length = 80)
    private String channel;

    @Column(name = "listing_id", nullable = false, length = 80)
    private String listingId;

    @Column(name = "price", nullable = false, precision = 15, scale = 2)
    private BigDecimal price;

    @Column(name = "error_message", length = 255)
    private String errorMessage;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "SYNCED";

    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getListingId() { return listingId; }
    public void setListingId(String listingId) { this.listingId = listingId; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
