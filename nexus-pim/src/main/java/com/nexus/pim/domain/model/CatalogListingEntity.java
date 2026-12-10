package com.nexus.pim.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "catalog_listings", schema = "pim")
public class CatalogListingEntity extends BaseTenantEntity {

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "channel", nullable = false, length = 60)
    private String channel;

    @Column(name = "completeness_pct", nullable = false)
    private int completenessPct = 100;

    @Column(name = "approval_status", nullable = false, length = 30)
    private String approvalStatus = "APPROVED";

    @Column(name = "published", nullable = false)
    private boolean published = false;

    public UUID getProductId() { return productId; }
    public void setProductId(UUID productId) { this.productId = productId; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public int getCompletenessPct() { return completenessPct; }
    public void setCompletenessPct(int completenessPct) { this.completenessPct = completenessPct; }
    public String getApprovalStatus() { return approvalStatus; }
    public void setApprovalStatus(String approvalStatus) { this.approvalStatus = approvalStatus; }
    public boolean isPublished() { return published; }
    public void setPublished(boolean published) { this.published = published; }
}
