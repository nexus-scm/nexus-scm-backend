package com.nexus.organization.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "locations", schema = "organization")
public class LocationEntity extends BaseTenantEntity {

    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;

    @Column(name = "zone", nullable = false, length = 60)
    private String zone;

    @Column(name = "aisle", length = 40)
    private String aisle;

    @Column(name = "bin_code", nullable = false, length = 60)
    private String binCode;

    @Column(name = "storage_type", nullable = false, length = 40)
    private String storageType = "PICKABLE";

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public UUID getFacilityId() { return facilityId; }
    public void setFacilityId(UUID facilityId) { this.facilityId = facilityId; }
    public String getZone() { return zone; }
    public void setZone(String zone) { this.zone = zone; }
    public String getAisle() { return aisle; }
    public void setAisle(String aisle) { this.aisle = aisle; }
    public String getBinCode() { return binCode; }
    public void setBinCode(String binCode) { this.binCode = binCode; }
    public String getStorageType() { return storageType; }
    public void setStorageType(String storageType) { this.storageType = storageType; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
