package com.nexus.procurement.api;

import com.nexus.procurement.application.ProcurementService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/procurement")
public class ProcurementController {

    private final ProcurementService procurementService;

    public ProcurementController(ProcurementService procurementService) {
        this.procurementService = procurementService;
    }

    @GetMapping("/suppliers")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_VIEW + "') or hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<ProcurementService.SupplierDto>> listSuppliers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(procurementService.listSuppliers(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/suppliers")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<ProcurementService.SupplierDto> createSupplier(@Valid @RequestBody CreateSupplierRequest request) {
        return ApiResponse.ok(procurementService.createSupplier(request.code(), request.name(), request.email(), request.leadTimeDays()));
    }

    @GetMapping("/purchase-orders")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_VIEW + "') or hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<ProcurementService.PurchaseOrderDto>> listPos(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(procurementService.listPurchaseOrders(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/purchase-orders")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<ProcurementService.PurchaseOrderDto> createPo(@Valid @RequestBody CreatePoRequest request) {
        List<ProcurementService.PoLineInput> lines = request.items().stream()
                .map(i -> new ProcurementService.PoLineInput(i.skuId(), i.sku(), i.productName(), i.orderedQty(), i.unitCost()))
                .toList();
        return ApiResponse.ok(procurementService.createPurchaseOrder(
                request.supplierId(), request.locationId(), request.currency(), request.expectedDelivery(), lines
        ));
    }

    @PostMapping("/purchase-orders/{id}/approve")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_APPROVE + "')")
    public ApiResponse<ProcurementService.PurchaseOrderDto> approve(@PathVariable UUID id) {
        return ApiResponse.ok(procurementService.approve(id));
    }

    @PostMapping("/purchase-orders/{id}/receive")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    public ApiResponse<ProcurementService.PurchaseOrderDto> receive(@PathVariable UUID id, @Valid @RequestBody ReceiveRequest request) {
        return ApiResponse.ok(procurementService.receiveGoods(id, request.sku(), request.receivedQty()));
    }

    @PostMapping("/purchase-orders/{id}/invoice-match")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    public ApiResponse<ProcurementService.PurchaseOrderDto> matchInvoice(@PathVariable UUID id, @Valid @RequestBody InvoiceMatchRequest request) {
        return ApiResponse.ok(procurementService.threeWayMatch(id, request.invoiceNumber(), request.invoiceAmount()));
    }

    public record CreateSupplierRequest(@NotBlank String code, @NotBlank String name, String email, int leadTimeDays) {}
    public record PoLineRequest(@NotNull UUID skuId, @NotBlank String sku, @NotBlank String productName, @NotNull @DecimalMin("0.0001") BigDecimal orderedQty, @NotNull @DecimalMin("0.00") BigDecimal unitCost) {}
    public record CreatePoRequest(@NotNull UUID supplierId, @NotNull UUID locationId, String currency, LocalDate expectedDelivery, @NotEmpty @Valid List<PoLineRequest> items) {}
    public record ReceiveRequest(@NotBlank String sku, @NotNull @DecimalMin("0.0001") BigDecimal receivedQty) {}
    public record InvoiceMatchRequest(@NotBlank String invoiceNumber, @NotNull @DecimalMin("0.00") BigDecimal invoiceAmount) {}
}
