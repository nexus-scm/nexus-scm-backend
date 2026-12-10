package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "picking_waves", schema = "wms")
public class PickingWaveEntity extends BaseTenantEntity {

    public enum Status { PLANNED, RELEASED, PICKING, PACKED, DISPATCHED }

    @Column(name = "wave_number", nullable = false, length = 60)
    private String waveNumber;

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "zone", length = 60)
    private String zone = "Zone A";

    @Column(name = "order_count", nullable = false)
    private int orderCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private Status status = Status.PLANNED;

    @Column(name = "released_at")
    private Instant releasedAt;

    public String getWaveNumber() { return waveNumber; }
    public void setWaveNumber(String waveNumber) { this.waveNumber = waveNumber; }
    public UUID getFacilityId() { return facilityId; }
    public void setFacilityId(UUID facilityId) { this.facilityId = facilityId; }
    public String getZone() { return zone; }
    public void setZone(String zone) { this.zone = zone; }
    public int getOrderCount() { return orderCount; }
    public void setOrderCount(int orderCount) { this.orderCount = orderCount; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getReleasedAt() { return releasedAt; }
    public void setReleasedAt(Instant releasedAt) { this.releasedAt = releasedAt; }
}
