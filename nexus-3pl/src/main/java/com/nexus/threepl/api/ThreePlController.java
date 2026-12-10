package com.nexus.threepl.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.threepl.domain.model.ThreePlClientEntity;
import com.nexus.threepl.domain.repository.ThreePlClientRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/3pl/clients")
public class ThreePlController {

    private final ThreePlClientRepository repository;

    public ThreePlController(ThreePlClientRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "')")
    public ApiResponse<List<ThreePlClientEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByClientNameAsc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    public ApiResponse<ThreePlClientEntity> create(@Valid @RequestBody CreateClientRequest request) {
        ThreePlClientEntity c = new ThreePlClientEntity();
        c.setTenantId(TenantContext.requireTenantId());
        c.setClientCode(request.clientCode().trim().toUpperCase());
        c.setClientName(request.clientName().trim());
        if (request.storageRatePerPallet() != null) c.setStorageRatePerPallet(request.storageRatePerPallet());
        if (request.pickPackRatePerOrder() != null) c.setPickPackRatePerOrder(request.pickPackRatePerOrder());
        return ApiResponse.ok(repository.save(c));
    }

    public record CreateClientRequest(@NotBlank String clientCode, @NotBlank String clientName,
                                      BigDecimal storageRatePerPallet, BigDecimal pickPackRatePerOrder) {}
}
