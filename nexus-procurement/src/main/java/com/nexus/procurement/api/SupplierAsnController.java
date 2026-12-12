package com.nexus.procurement.api;

import com.nexus.procurement.domain.model.AsnSubmissionEntity;
import com.nexus.procurement.domain.repository.AsnSubmissionRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/procurement/asn")
public class SupplierAsnController {

    private final AsnSubmissionRepository repository;

    public SupplierAsnController(AsnSubmissionRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<AsnSubmissionEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional
    public ApiResponse<AsnSubmissionEntity> submit(@Valid @RequestBody SubmitAsnRequest req) {
        AsnSubmissionEntity asn = new AsnSubmissionEntity();
        asn.setTenantId(TenantContext.requireTenantId());
        asn.setPoNumber(req.poNumber().trim().toUpperCase());
        asn.setAsnNumber("ASN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        asn.setSscc18("0038491029" + String.format("%08d", Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100000000L)));
        asn.setDestination(req.destination().trim());
        asn.setUnits(req.units());
        asn.setCartons(req.cartons());
        asn.setCarrier(req.carrier().trim());
        asn.setEtaDate(req.etaDate().trim());
        asn.setStatus("ASN_SUBMITTED");
        return ApiResponse.ok(repository.save(asn));
    }

    public record SubmitAsnRequest(
            @NotBlank String poNumber,
            @NotBlank String destination,
            @Min(1) int units,
            @Min(1) int cartons,
            @NotBlank String carrier,
            @NotBlank String etaDate) {}
}
