package com.nexus.procurement.domain.model;

import com.nexus.shared.domain.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "asn_submissions", schema = "procurement")
public class AsnSubmissionEntity extends BaseTenantEntity {

    @Column(name = "po_number", nullable = false, length = 60)
    private String poNumber;

    @Column(name = "asn_number", nullable = false, length = 60)
    private String asnNumber;

    @Column(name = "sscc18", nullable = false, length = 40)
    private String sscc18;

    @Column(name = "destination", nullable = false, length = 120)
    private String destination;

    @Column(name = "units", nullable = false)
    private int units;

    @Column(name = "cartons", nullable = false)
    private int cartons;

    @Column(name = "carrier", nullable = false, length = 100)
    private String carrier;

    @Column(name = "eta_date", nullable = false, length = 30)
    private String etaDate;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "ASN_SUBMITTED";

    public String getPoNumber() { return poNumber; }
    public void setPoNumber(String poNumber) { this.poNumber = poNumber; }
    public String getAsnNumber() { return asnNumber; }
    public void setAsnNumber(String asnNumber) { this.asnNumber = asnNumber; }
    public String getSscc18() { return sscc18; }
    public void setSscc18(String sscc18) { this.sscc18 = sscc18; }
    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }
    public int getUnits() { return units; }
    public void setUnits(int units) { this.units = units; }
    public int getCartons() { return cartons; }
    public void setCartons(int cartons) { this.cartons = cartons; }
    public String getCarrier() { return carrier; }
    public void setCarrier(String carrier) { this.carrier = carrier; }
    public String getEtaDate() { return etaDate; }
    public void setEtaDate(String etaDate) { this.etaDate = etaDate; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
