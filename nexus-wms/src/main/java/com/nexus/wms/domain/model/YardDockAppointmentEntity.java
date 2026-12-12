package com.nexus.wms.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "yard_dock_appointments", schema = "wms")
public class YardDockAppointmentEntity extends BaseTenantEntity {

    @Column(name = "door_code", nullable = false, length = 40)
    private String doorCode = "YARD-A1";

    @Column(name = "trailer_carrier", nullable = false, length = 150)
    private String trailerCarrier;

    @Column(name = "direction_ref", nullable = false, length = 120)
    private String directionRef;

    @Column(name = "dwell_minutes", nullable = false)
    private int dwellMinutes = 0;

    @Column(name = "status", nullable = false, length = 40)
    private String status = "YARD_WAITING";

    public String getDoorCode() { return doorCode; }
    public void setDoorCode(String doorCode) { this.doorCode = doorCode; }
    public String getTrailerCarrier() { return trailerCarrier; }
    public void setTrailerCarrier(String trailerCarrier) { this.trailerCarrier = trailerCarrier; }
    public String getDirectionRef() { return directionRef; }
    public void setDirectionRef(String directionRef) { this.directionRef = directionRef; }
    public int getDwellMinutes() { return dwellMinutes; }
    public void setDwellMinutes(int dwellMinutes) { this.dwellMinutes = dwellMinutes; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
