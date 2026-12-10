package com.nexus.logistics.api;

import com.nexus.logistics.application.LogisticsService;
import com.nexus.logistics.domain.model.ShipmentEntity;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/logistics")
public class LogisticsController {

    private final LogisticsService logisticsService;

    public LogisticsController(LogisticsService logisticsService) {
        this.logisticsService = logisticsService;
    }

    @GetMapping("/carriers")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<List<LogisticsService.CarrierDto>> listCarriers() {
        return ApiResponse.ok(logisticsService.listCarriers());
    }

    @PostMapping("/carriers")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<LogisticsService.CarrierDto> createCarrier(@Valid @RequestBody CreateCarrierRequest request) {
        return ApiResponse.ok(logisticsService.createCarrier(request.code(), request.name(), request.serviceLevel()));
    }

    @GetMapping("/shipments")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<LogisticsService.ShipmentDto>> listShipments(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(logisticsService.listShipments(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/shipments")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    public ApiResponse<LogisticsService.ShipmentDto> createShipment(@Valid @RequestBody CreateShipmentRequest request) {
        return ApiResponse.ok(logisticsService.createShipment(
                request.orderId(), request.carrierId(), request.awbNumber(), request.manifestNumber(), request.reversePickup()
        ));
    }

    @PatchMapping("/shipments/{id}/status")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    public ApiResponse<LogisticsService.ShipmentDto> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateStatusRequest request) {
        return ApiResponse.ok(logisticsService.updateStatus(id, request.status(), request.ndrReason()));
    }

    public record CreateCarrierRequest(@NotBlank String code, @NotBlank String name, String serviceLevel) {}
    public record CreateShipmentRequest(@NotNull UUID orderId, @NotNull UUID carrierId, String awbNumber, String manifestNumber, boolean reversePickup) {}
    public record UpdateStatusRequest(@NotNull ShipmentEntity.Status status, String ndrReason) {}
}
