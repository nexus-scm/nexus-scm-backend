package com.nexus.inventory.api;

import com.nexus.inventory.application.InventoryService;
import com.nexus.inventory.application.ReservationService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

    private final InventoryService inventoryService;
    private final ReservationService reservationService;

    public InventoryController(InventoryService inventoryService, ReservationService reservationService) {
        this.inventoryService = inventoryService;
        this.reservationService = reservationService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<PageResponse<InventoryService.StockBalanceDto>> listBalances(
            @RequestParam(required = false) String sku,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(inventoryService.listBalances(sku, PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/ledger")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<PageResponse<InventoryService.LedgerEntryDto>> listLedger(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(inventoryService.listLedger(PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/replenishment")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<List<InventoryService.StockBalanceDto>> listLowStock() {
        return ApiResponse.ok(inventoryService.listLowStock());
    }

    @PostMapping("/adjustments")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_ADJUST + "')")
    public ApiResponse<InventoryService.StockBalanceDto> adjust(@Valid @RequestBody AdjustRequest request) {
        return ApiResponse.ok(inventoryService.adjustStock(
                request.skuId(), request.sku(), request.locationId(), request.delta(),
                request.lotNumber(), request.expiryDate(), request.reorderPoint(), request.reason()
        ));
    }

    @PostMapping("/reservations")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_RESERVE + "')")
    public ApiResponse<ReservationService.ReservationDto> reserve(@Valid @RequestBody ReserveRequest request) {
        return ApiResponse.ok(reservationService.reserveStock(
                request.orderId(), request.skuId(), request.sku(), request.locationId(), request.quantity()
        ));
    }

    @DeleteMapping("/reservations/orders/{orderId}")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_RESERVE + "')")
    public ApiResponse<Void> releaseOrder(@PathVariable UUID orderId) {
        reservationService.releaseReservationsForOrder(orderId);
        return ApiResponse.ok(null);
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_TRANSFER + "')")
    public ApiResponse<InventoryService.TransferDto> transfer(@Valid @RequestBody TransferRequest request) {
        return ApiResponse.ok(inventoryService.transferStock(
                request.skuId(), request.sku(), request.fromLocationId(), request.toLocationId(), request.quantity(), request.reason()
        ));
    }

    public record AdjustRequest(
            @NotNull UUID skuId, @NotBlank String sku, @NotNull UUID locationId,
            @NotNull BigDecimal delta, String lotNumber, LocalDate expiryDate,
            BigDecimal reorderPoint, @NotBlank String reason
    ) {}

    public record ReserveRequest(
            @NotNull UUID orderId, @NotNull UUID skuId, @NotBlank String sku,
            @NotNull UUID locationId, @NotNull @DecimalMin("0.0001") BigDecimal quantity
    ) {}

    public record TransferRequest(
            @NotNull UUID skuId, @NotBlank String sku, @NotNull UUID fromLocationId,
            @NotNull UUID toLocationId, @NotNull @DecimalMin("0.0001") BigDecimal quantity, @NotBlank String reason
    ) {}
}
