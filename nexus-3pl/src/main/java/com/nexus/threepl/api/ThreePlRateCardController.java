package com.nexus.threepl.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.threepl.domain.model.ThreePlRateCardEntity;
import com.nexus.threepl.domain.repository.ThreePlRateCardRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/3pl/rate-cards")
public class ThreePlRateCardController {

    private final ThreePlRateCardRepository repository;

    public ThreePlRateCardController(ThreePlRateCardRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ThreePlRateCardEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByClientNameAsc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    @Transactional
    public ApiResponse<ThreePlRateCardEntity> create(@Valid @RequestBody CreateRateCardRequest req) {
        ThreePlRateCardEntity rc = new ThreePlRateCardEntity();
        rc.setTenantId(TenantContext.requireTenantId());
        rc.setClientName(req.clientName().trim());
        if (req.storagePalletDay() != null) rc.setStoragePalletDay(req.storagePalletDay());
        if (req.inboundPerCarton() != null) rc.setInboundPerCarton(req.inboundPerCarton());
        if (req.pickPackOrder() != null) rc.setPickPackOrder(req.pickPackOrder());
        if (req.vasLabel() != null) rc.setVasLabel(req.vasLabel());
        return ApiResponse.ok(repository.save(rc));
    }

    public record CreateRateCardRequest(
            @NotBlank String clientName,
            @DecimalMin("0.00") BigDecimal storagePalletDay,
            @DecimalMin("0.00") BigDecimal inboundPerCarton,
            @DecimalMin("0.00") BigDecimal pickPackOrder,
            @DecimalMin("0.00") BigDecimal vasLabel) {}
}
