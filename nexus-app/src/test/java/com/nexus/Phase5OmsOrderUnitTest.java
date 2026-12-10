package com.nexus;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.application.ReservationService;
import com.nexus.oms.application.OrderService;
import com.nexus.oms.domain.model.SalesOrderEntity;
import com.nexus.oms.domain.repository.SalesOrderRepository;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Phase5OmsOrderUnitTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void createOrderCalculatesTotalAndDeduplicatesExternalOrderId() {
        UUID tenantId = UUID.randomUUID();
        TenantContext.set(tenantId, UUID.randomUUID(), "oms@nexus.io", false, null);

        SalesOrderRepository orderRepo = Mockito.mock(SalesOrderRepository.class);
        ReservationService resService = Mockito.mock(ReservationService.class);
        OutboxService outbox = Mockito.mock(OutboxService.class);
        AuditService audit = Mockito.mock(AuditService.class);

        OrderService orderService = new OrderService(orderRepo, resService, outbox, audit);

        when(orderRepo.existsByTenantIdAndChannelIgnoreCaseAndExternalOrderId(tenantId, "SHOPIFY", "SHP-1001"))
                .thenReturn(false)
                .thenReturn(true);
        when(orderRepo.save(any())).thenAnswer(inv -> {
            SalesOrderEntity e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });

        var created = orderService.createOrder("Shopify", "SHP-1001", "Acme Retail", UUID.randomUUID(), "USD",
                List.of(new OrderService.OrderLineInput(UUID.randomUUID(), "NX-PRO-400", "Gateway", new BigDecimal("2"), new BigDecimal("1200.00"))));

        assertEquals(new BigDecimal("2400.00"), created.totalAmount());
        assertEquals("SHOPIFY", created.channel());

        assertThrows(ConflictException.class, () -> orderService.createOrder("Shopify", "SHP-1001", "Acme Retail", null, "USD",
                List.of(new OrderService.OrderLineInput(UUID.randomUUID(), "NX-PRO-400", "Gateway", new BigDecimal("1"), new BigDecimal("1200.00")))));
    }

    @Test
    void cancelOrderReleasesInventoryReservations() {
        UUID tenantId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        TenantContext.set(tenantId, UUID.randomUUID(), "oms@nexus.io", false, null);

        SalesOrderRepository orderRepo = Mockito.mock(SalesOrderRepository.class);
        ReservationService resService = Mockito.mock(ReservationService.class);
        OutboxService outbox = Mockito.mock(OutboxService.class);
        AuditService audit = Mockito.mock(AuditService.class);

        OrderService orderService = new OrderService(orderRepo, resService, outbox, audit);

        SalesOrderEntity order = new SalesOrderEntity();
        order.setId(orderId);
        order.setTenantId(tenantId);
        order.setOrderNumber("ORD-999");
        order.setStatus(SalesOrderEntity.Status.ALLOCATED);

        when(orderRepo.findByIdAndTenantId(orderId, tenantId)).thenReturn(Optional.of(order));
        when(orderRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var cancelled = orderService.cancelOrder(orderId, "Customer requested");
        assertEquals("CANCELLED", cancelled.status());
        verify(resService, times(1)).releaseReservationsForOrder(orderId);
    }
}
