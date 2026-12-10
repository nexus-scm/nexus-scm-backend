package com.nexus.omnichannel.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "store_fulfillment_tasks", schema = "oms")
public class StoreFulfillmentTaskEntity extends BaseTenantEntity {

    @Column(name = "ticket_number", nullable = false, length = 60)
    private String ticketNumber;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "store_facility_id", nullable = false)
    private UUID storeFacilityId;

    @Column(name = "fulfillment_mode", nullable = false, length = 30)
    private String fulfillmentMode = "BOPIS";

    @Column(name = "status", nullable = false, length = 30)
    private String status = "PENDING";

    public String getTicketNumber() { return ticketNumber; }
    public void setTicketNumber(String ticketNumber) { this.ticketNumber = ticketNumber; }
    public UUID getOrderId() { return orderId; }
    public void setOrderId(UUID orderId) { this.orderId = orderId; }
    public UUID getStoreFacilityId() { return storeFacilityId; }
    public void setStoreFacilityId(UUID storeFacilityId) { this.storeFacilityId = storeFacilityId; }
    public String getFulfillmentMode() { return fulfillmentMode; }
    public void setFulfillmentMode(String fulfillmentMode) { this.fulfillmentMode = fulfillmentMode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
