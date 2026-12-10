package com.nexus.inventory.application;

import com.nexus.inventory.domain.model.InventoryLedgerEntryEntity;
import com.nexus.inventory.domain.model.InventoryReservationEntity;
import com.nexus.inventory.domain.model.StockBalanceEntity;
import com.nexus.inventory.domain.repository.InventoryReservationRepository;
import com.nexus.inventory.domain.repository.StockBalanceRepository;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ReservationService {

    private final StockBalanceRepository balanceRepository;
    private final InventoryReservationRepository reservationRepository;
    private final InventoryService inventoryService;
    private final OutboxService outboxService;

    public ReservationService(
            StockBalanceRepository balanceRepository,
            InventoryReservationRepository reservationRepository,
            InventoryService inventoryService,
            OutboxService outboxService
    ) {
        this.balanceRepository = balanceRepository;
        this.reservationRepository = reservationRepository;
        this.inventoryService = inventoryService;
        this.outboxService = outboxService;
    }

    @Transactional
    public ReservationDto reserveStock(UUID orderId, UUID skuId, String sku, UUID locationId, BigDecimal quantity) {
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("INVALID_QUANTITY", "Reservation quantity must be positive", HttpStatus.BAD_REQUEST);
        }
        UUID tenantId = TenantContext.requireTenantId();
        String normalizedSku = sku.trim().toUpperCase();

        StockBalanceEntity balance = balanceRepository.findForUpdate(tenantId, skuId, locationId)
                .orElseThrow(() -> new ConflictException("OUT_OF_STOCK", "No stock balance for SKU " + normalizedSku));

        if (balance.getAvailableQuantity().compareTo(quantity) < 0) {
            throw new ConflictException("INSUFFICIENT_STOCK",
                    "Insufficient ATP for SKU " + normalizedSku + ": available=" + balance.getAvailableQuantity() + ", requested=" + quantity);
        }

        balance.setReservedQuantity(balance.getReservedQuantity().add(quantity));
        balanceRepository.save(balance);

        InventoryReservationEntity res = new InventoryReservationEntity();
        res.setTenantId(tenantId);
        res.setOrderId(orderId);
        res.setSkuId(skuId);
        res.setSku(normalizedSku);
        res.setLocationId(locationId);
        res.setQuantity(quantity);
        InventoryReservationEntity saved = reservationRepository.save(res);

        inventoryService.recordLedger(tenantId, balance.getId(), skuId, normalizedSku, locationId,
                InventoryLedgerEntryEntity.MovementType.RESERVE, quantity.negate(), "ORDER", orderId.toString(), "Atomic stock reservation");

        outboxService.enqueue(KafkaTopics.INVENTORY_EVENTS_V1, "StockReserved", orderId,
                Map.of("orderId", orderId.toString(), "sku", normalizedSku, "locationId", locationId.toString(), "quantity", quantity));

        return ReservationDto.from(saved);
    }

    @Transactional
    public void releaseReservationsForOrder(UUID orderId) {
        UUID tenantId = TenantContext.requireTenantId();
        List<InventoryReservationEntity> active = reservationRepository
                .findByTenantIdAndOrderIdAndStatus(tenantId, orderId, InventoryReservationEntity.Status.ACTIVE);

        for (InventoryReservationEntity res : active) {
            balanceRepository.findForUpdate(tenantId, res.getSkuId(), res.getLocationId()).ifPresent(balance -> {
                BigDecimal nextReserved = balance.getReservedQuantity().subtract(res.getQuantity());
                balance.setReservedQuantity(nextReserved.compareTo(BigDecimal.ZERO) > 0 ? nextReserved : BigDecimal.ZERO);
                balanceRepository.save(balance);
                inventoryService.recordLedger(tenantId, balance.getId(), res.getSkuId(), res.getSku(), res.getLocationId(),
                        InventoryLedgerEntryEntity.MovementType.RELEASE, res.getQuantity(), "ORDER", orderId.toString(), "Reservation released");
            });
            res.setStatus(InventoryReservationEntity.Status.RELEASED);
            reservationRepository.save(res);
        }

        if (!active.isEmpty()) {
            outboxService.enqueue(KafkaTopics.INVENTORY_EVENTS_V1, "StockReleased", orderId,
                    Map.of("orderId", orderId.toString(), "releasedLines", active.size()));
        }
    }

    public record ReservationDto(UUID id, UUID orderId, UUID skuId, String sku, UUID locationId, BigDecimal quantity, String status) {
        public static ReservationDto from(InventoryReservationEntity r) {
            return new ReservationDto(r.getId(), r.getOrderId(), r.getSkuId(), r.getSku(), r.getLocationId(), r.getQuantity(), r.getStatus().name());
        }
    }
}
