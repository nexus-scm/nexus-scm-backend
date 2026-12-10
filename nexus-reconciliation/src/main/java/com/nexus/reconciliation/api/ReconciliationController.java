package com.nexus.reconciliation.api;

import com.nexus.reconciliation.application.ReconciliationService;
import com.nexus.reconciliation.domain.model.SettlementEntity;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reconciliation/settlements")
public class ReconciliationController {

    private final ReconciliationService service;

    public ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "') or hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    public ApiResponse<PageResponse<SettlementEntity>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(service.list(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    public ApiResponse<SettlementEntity> create(@Valid @RequestBody CreateSettlementRequest request) {
        return ApiResponse.ok(service.create(
                request.settlementType(), request.partnerName(), request.grossAmount(),
                request.feeAmount(), request.varianceAmount(), request.currency()
        ));
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    public ApiResponse<SettlementEntity> approve(@PathVariable UUID id) {
        return ApiResponse.ok(service.approve(id));
    }

    public record CreateSettlementRequest(
            SettlementEntity.SettlementType settlementType,
            @NotBlank String partnerName,
            @NotNull @DecimalMin("0.00") BigDecimal grossAmount,
            @DecimalMin("0.00") BigDecimal feeAmount,
            BigDecimal varianceAmount,
            String currency
    ) {}
}
