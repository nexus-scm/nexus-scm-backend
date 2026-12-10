package com.nexus.tms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "freight_loads", schema = "logistics")
public class FreightLoadEntity extends BaseTenantEntity {

    @Column(name = "load_number", nullable = false, length = 60)
    private String loadNumber;

    @Column(name = "carrier_code", nullable = false, length = 60)
    private String carrierCode;

    @Column(name = "origin_facility_id", nullable = false)
    private UUID originFacilityId;

    @Column(name = "destination_region", nullable = false, length = 80)
    private String destinationRegion;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "PLANNED";

    public String getLoadNumber() { return loadNumber; }
    public void setLoadNumber(String loadNumber) { this.loadNumber = loadNumber; }
    public String getCarrierCode() { return carrierCode; }
    public void setCarrierCode(String carrierCode) { this.carrierCode = carrierCode; }
    public UUID getOriginFacilityId() { return originFacilityId; }
    public void setOriginFacilityId(UUID originFacilityId) { this.originFacilityId = originFacilityId; }
    public String getDestinationRegion() { return destinationRegion; }
    public void setDestinationRegion(String destinationRegion) { this.destinationRegion = destinationRegion; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
