package com.nexus.oms.application;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.application.ReservationService;
import com.nexus.oms.domain.model.OrderLineEntity;
import com.nexus.oms.domain.model.SalesOrderEntity;
import com.nexus.oms.domain.repository.SalesOrderRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderService {

    private final SalesOrderRepository orderRepository;
    private final ReservationService reservationService;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public OrderService(
            SalesOrderRepository orderRepository,
            ReservationService reservationService,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.orderRepository = orderRepository;
        this.reservationService = reservationService;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderDto> listOrders(SalesOrderEntity.Status status, Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        Page<SalesOrderEntity> page = status != null
                ? orderRepository.findByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, status, pageable)
                : orderRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable);
        return PageResponse.from(page.map(OrderDto::from));
    }

    @Transactional(readOnly = true)
    public OrderDto getOrder(UUID id) {
        return orderRepository.findByIdAndTenantId(id, TenantContext.requireTenantId())
                .map(OrderDto::from)
                .orElseThrow(() -> new ResourceNotFoundException("SalesOrder", id));
    }

    @Transactional
    public OrderDto createOrder(String channel, String externalOrderId, String customerName,
                                UUID locationId, String currency, List<OrderLineInput> lines) {
        UUID tenantId = TenantContext.requireTenantId();
        String normChannel = channel != null && !channel.isBlank() ? channel.trim().toUpperCase() : "DIRECT";

        if (externalOrderId != null && !externalOrderId.isBlank()
                && orderRepository.existsByTenantIdAndChannelIgnoreCaseAndExternalOrderId(tenantId, normChannel, externalOrderId.trim())) {
            throw new ConflictException("DUPLICATE_ORDER", "Duplicate channel order: " + externalOrderId);
        }

        SalesOrderEntity order = new SalesOrderEntity();
        order.setTenantId(tenantId);
        order.setOrderNumber("ORD-" + System.currentTimeMillis());
        order.setExternalOrderId(externalOrderId);
        order.setChannel(normChannel);
        order.setCustomerName(customerName.trim());
        order.setLocationId(locationId);
        order.setCurrency(currency != null && !currency.isBlank() ? currency : "USD");

        BigDecimal total = BigDecimal.ZERO;
        for (OrderLineInput l : lines) {
            OrderLineEntity line = new OrderLineEntity();
            line.setSkuId(l.skuId());
            line.setSku(l.sku().trim().toUpperCase());
            line.setProductName(l.productName().trim());
            line.setQuantity(l.quantity());
            line.setUnitPrice(l.unitPrice());
            order.addLine(line);
            total = total.add(l.unitPrice().multiply(l.quantity()));
        }
        order.setTotalAmount(total);
        SalesOrderEntity saved = orderRepository.save(order);

        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "OrderCreated", saved.getId(),
                Map.of("orderNumber", saved.getOrderNumber(), "channel", saved.getChannel(), "total", total));
        auditService.record(tenantId, "BUSINESS", "ORDER_CREATED", "SALES_ORDER", saved.getId().toString(), saved.getOrderNumber());
        return OrderDto.from(saved);
    }

    @Transactional
    public OrderDto allocateOrder(UUID orderId, UUID locationId) {
        UUID tenantId = TenantContext.requireTenantId();
        SalesOrderEntity order = orderRepository.findByIdAndTenantId(orderId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("SalesOrder", orderId));

        UUID targetLoc = locationId != null ? locationId : order.getLocationId();
        if (targetLoc == null) {
            throw new BusinessException("LOCATION_REQUIRED", "Fulfillment location must be assigned before allocation", HttpStatus.BAD_REQUEST);
        }
        order.setLocationId(targetLoc);

        int allocatedLines = 0;
        for (OrderLineEntity line : order.getLines()) {
            BigDecimal remaining = line.getQuantity().subtract(line.getAllocatedQty());
            if (remaining.compareTo(BigDecimal.ZERO) > 0) {
                try {
                    reservationService.reserveStock(order.getId(), line.getSkuId(), line.getSku(), targetLoc, remaining);
                    line.setAllocatedQty(line.getQuantity());
                    allocatedLines++;
                } catch (ConflictException ex) {
                    order.setExceptionReason(ex.getMessage());
                }
            } else {
                allocatedLines++;
            }
        }

        if (allocatedLines == order.getLines().size()) {
            order.setStatus(SalesOrderEntity.Status.ALLOCATED);
            order.setExceptionReason(null);
        } else if (allocatedLines > 0) {
            order.setStatus(SalesOrderEntity.Status.PARTIALLY_ALLOCATED);
        } else {
            order.setStatus(SalesOrderEntity.Status.EXCEPTION);
        }

        SalesOrderEntity saved = orderRepository.save(order);
        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "OrderAllocated", saved.getId(),
                Map.of("orderNumber", saved.getOrderNumber(), "status", saved.getStatus().name()));
        return OrderDto.from(saved);
    }

    @Transactional
    public OrderDto cancelOrder(UUID orderId, String reason) {
        UUID tenantId = TenantContext.requireTenantId();
        SalesOrderEntity order = orderRepository.findByIdAndTenantId(orderId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("SalesOrder", orderId));

        if (order.getStatus() == SalesOrderEntity.Status.SHIPPED || order.getStatus() == SalesOrderEntity.Status.DELIVERED) {
            throw new BusinessException("CANNOT_CANCEL", "Cannot cancel order in status " + order.getStatus(), HttpStatus.BAD_REQUEST);
        }

        reservationService.releaseReservationsForOrder(orderId);
        order.setStatus(SalesOrderEntity.Status.CANCELLED);
        order.setExceptionReason(reason);
        SalesOrderEntity saved = orderRepository.save(order);

        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "OrderCancelled", saved.getId(),
                Map.of("orderNumber", saved.getOrderNumber(), "reason", reason != null ? reason : ""));
        auditService.record(tenantId, "BUSINESS", "ORDER_CANCELLED", "SALES_ORDER", orderId.toString(), saved.getOrderNumber());
        return OrderDto.from(saved);
    }

    public record OrderLineInput(UUID skuId, String sku, String productName, BigDecimal quantity, BigDecimal unitPrice) {}
    public record OrderLineDto(UUID id, UUID skuId, String sku, String productName, BigDecimal quantity, BigDecimal allocatedQty, BigDecimal unitPrice) {
        public static OrderLineDto from(OrderLineEntity l) {
            return new OrderLineDto(l.getId(), l.getSkuId(), l.getSku(), l.getProductName(), l.getQuantity(), l.getAllocatedQty(), l.getUnitPrice());
        }
    }
    public record OrderDto(UUID id, String orderNumber, String externalOrderId, String channel, String customerName,
                           UUID locationId, String status, BigDecimal totalAmount, String currency,
                           String exceptionReason, List<OrderLineDto> lines, Instant createdAt) {
        public static OrderDto from(SalesOrderEntity o) {
            return new OrderDto(o.getId(), o.getOrderNumber(), o.getExternalOrderId(), o.getChannel(), o.getCustomerName(),
                    o.getLocationId(), o.getStatus().name(), o.getTotalAmount(), o.getCurrency(), o.getExceptionReason(),
                    o.getLines().stream().map(OrderLineDto::from).toList(), o.getCreatedAt());
        }
    }
}
