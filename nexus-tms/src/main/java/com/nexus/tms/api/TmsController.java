package com.nexus.tms.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.tms.domain.model.FreightLoadEntity;
import com.nexus.tms.domain.repository.FreightLoadRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tms/loads")
public class TmsController {

    private final FreightLoadRepository loadRepository;

    public TmsController(FreightLoadRepository loadRepository) {
        this.loadRepository = loadRepository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<FreightLoadEntity>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(PageResponse.from(loadRepository.findByTenantIdOrderByCreatedAtDesc(
                TenantContext.requireTenantId(), PageRequest.of(page, Math.min(size, 100)))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    public ApiResponse<FreightLoadEntity> create(@Valid @RequestBody CreateLoadRequest request) {
        FreightLoadEntity load = new FreightLoadEntity();
        load.setTenantId(TenantContext.requireTenantId());
        load.setLoadNumber("LD-" + System.currentTimeMillis());
        load.setCarrierCode(request.carrierCode().trim().toUpperCase());
        load.setOriginFacilityId(request.originFacilityId());
        load.setDestinationRegion(request.destinationRegion());
        return ApiResponse.ok(loadRepository.save(load));
    }

    public record CreateLoadRequest(@NotBlank String carrierCode, @NotNull UUID originFacilityId, @NotBlank String destinationRegion) {}
}
