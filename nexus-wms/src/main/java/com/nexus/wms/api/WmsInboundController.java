package com.nexus.wms.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.wms.application.WmsInboundService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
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

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/warehouse/grn")
public class WmsInboundController {

    private final WmsInboundService inboundService;

    public WmsInboundController(WmsInboundService inboundService) {
        this.inboundService = inboundService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "') or hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<PageResponse<WmsInboundService.GrnDto>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(inboundService.listGrns(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    public ApiResponse<WmsInboundService.GrnDto> create(@Valid @RequestBody CreateGrnRequest request) {
        return ApiResponse.ok(inboundService.createGrn(request.facilityId(), request.poNumber(), request.sku(), request.receivedQty()));
    }

    @PatchMapping("/{id}/putaway")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_APPROVE + "')")
    public ApiResponse<WmsInboundService.GrnDto> putaway(@PathVariable UUID id, @Valid @RequestBody PutawayRequest request) {
        return ApiResponse.ok(inboundService.completePutaway(id, request.putawayBin()));
    }

    public record CreateGrnRequest(@NotNull UUID facilityId, String poNumber, @NotBlank String sku, @NotNull @DecimalMin("0.0001") BigDecimal receivedQty) {}
    public record PutawayRequest(@NotBlank String putawayBin) {}
}
