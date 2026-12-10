package com.nexus.oms.api;

import com.nexus.oms.application.OrderService;
import com.nexus.oms.domain.model.SalesOrderEntity;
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
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<OrderService.OrderDto>> list(
            @RequestParam(required = false) SalesOrderEntity.Status status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(orderService.listOrders(status, PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<OrderService.OrderDto> get(@PathVariable UUID id) {
        return ApiResponse.ok(orderService.getOrder(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_CREATE + "')")
    public ApiResponse<OrderService.OrderDto> create(@Valid @RequestBody CreateOrderRequest request) {
        List<OrderService.OrderLineInput> lines = request.lines().stream()
                .map(l -> new OrderService.OrderLineInput(l.skuId(), l.sku(), l.productName(), l.quantity(), l.unitPrice()))
                .toList();
        return ApiResponse.ok(orderService.createOrder(
                request.channel(), request.externalOrderId(), request.customerName(),
                request.locationId(), request.currency(), lines
        ));
    }

    @PostMapping("/{id}/allocate")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    public ApiResponse<OrderService.OrderDto> allocate(@PathVariable UUID id, @RequestBody(required = false) AllocateRequest request) {
        return ApiResponse.ok(orderService.allocateOrder(id, request != null ? request.locationId() : null));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_CANCEL + "')")
    public ApiResponse<OrderService.OrderDto> cancel(@PathVariable UUID id, @RequestBody(required = false) CancelRequest request) {
        return ApiResponse.ok(orderService.cancelOrder(id, request != null ? request.reason() : "Cancelled by user"));
    }

    public record OrderLineRequest(@NotNull UUID skuId, @NotBlank String sku, @NotBlank String productName, @NotNull @DecimalMin("0.0001") BigDecimal quantity, @NotNull @DecimalMin("0.00") BigDecimal unitPrice) {}
    public record CreateOrderRequest(String channel, String externalOrderId, @NotBlank String customerName, UUID locationId, String currency, @NotEmpty @Valid List<OrderLineRequest> lines) {}
    public record AllocateRequest(UUID locationId) {}
    public record CancelRequest(String reason) {}
}
