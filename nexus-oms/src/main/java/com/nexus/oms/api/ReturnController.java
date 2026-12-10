package com.nexus.oms.api;

import com.nexus.oms.application.ReturnService;
import com.nexus.oms.domain.model.ReturnRequestEntity;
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
@RequestMapping("/api/v1/returns")
public class ReturnController {

    private final ReturnService returnService;

    public ReturnController(ReturnService returnService) {
        this.returnService = returnService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<ReturnRequestEntity>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(returnService.list(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_CREATE + "')")
    public ApiResponse<ReturnRequestEntity> create(@Valid @RequestBody CreateReturnRequest request) {
        return ApiResponse.ok(returnService.create(
                request.orderId(), request.skuId(), request.sku(), request.locationId(),
                request.quantity(), request.refundAmount(), request.reason()
        ));
    }

    @PatchMapping("/{id}/qc")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_APPROVE + "')")
    public ApiResponse<ReturnRequestEntity> qc(@PathVariable UUID id, @RequestBody QcRequest request) {
        return ApiResponse.ok(returnService.inspectQc(id, request.passed()));
    }

    @PostMapping("/{id}/restock")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_ADJUST + "')")
    public ApiResponse<ReturnRequestEntity> restock(@PathVariable UUID id) {
        return ApiResponse.ok(returnService.restockAndRefund(id));
    }

    public record CreateReturnRequest(@NotNull UUID orderId, @NotNull UUID skuId, @NotBlank String sku,
                                      @NotNull UUID locationId, @NotNull @DecimalMin("0.0001") BigDecimal quantity,
                                      BigDecimal refundAmount, String reason) {}
    public record QcRequest(boolean passed) {}
}
