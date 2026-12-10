package com.nexus.wms.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.wms.application.WmsOutboundService;
import com.nexus.wms.domain.model.PickingWaveEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/warehouse/waves")
public class WmsOutboundController {

    private final WmsOutboundService outboundService;

    public WmsOutboundController(WmsOutboundService outboundService) {
        this.outboundService = outboundService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "') or hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<PageResponse<WmsOutboundService.WaveDto>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(outboundService.listWaves(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    public ApiResponse<WmsOutboundService.WaveDto> create(@Valid @RequestBody CreateWaveRequest request) {
        return ApiResponse.ok(outboundService.createWave(request.facilityId(), request.zone(), request.orderCount()));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    public ApiResponse<WmsOutboundService.WaveDto> transition(@PathVariable UUID id, @Valid @RequestBody TransitionWaveRequest request) {
        return ApiResponse.ok(outboundService.transitionWave(id, request.status()));
    }

    public record CreateWaveRequest(@NotNull UUID facilityId, String zone, @Min(1) int orderCount) {}
    public record TransitionWaveRequest(@NotNull PickingWaveEntity.Status status) {}
}
