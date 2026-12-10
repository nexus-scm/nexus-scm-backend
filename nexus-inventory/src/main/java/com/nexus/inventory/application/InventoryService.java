package com.nexus.inventory.application;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.domain.model.InventoryLedgerEntryEntity;
import com.nexus.inventory.domain.model.InventoryTransferEntity;
import com.nexus.inventory.domain.model.StockBalanceEntity;
import com.nexus.inventory.domain.repository.InventoryLedgerRepository;
import com.nexus.inventory.domain.repository.InventoryTransferRepository;
import com.nexus.inventory.domain.repository.StockBalanceRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class InventoryService {

    private final StockBalanceRepository balanceRepository;
    private final InventoryLedgerRepository ledgerRepository;
    private final InventoryTransferRepository transferRepository;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public InventoryService(
            StockBalanceRepository balanceRepository,
            InventoryLedgerRepository ledgerRepository,
            InventoryTransferRepository transferRepository,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.balanceRepository = balanceRepository;
        this.ledgerRepository = ledgerRepository;
        this.transferRepository = transferRepository;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<StockBalanceDto> listBalances(String skuFilter, Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        Page<StockBalanceEntity> page = (skuFilter != null && !skuFilter.isBlank())
                ? balanceRepository.findByTenantIdAndSkuContainingIgnoreCaseOrderBySkuAsc(tenantId, skuFilter.trim(), pageable)
                : balanceRepository.findByTenantIdOrderBySkuAsc(tenantId, pageable);
        return PageResponse.from(page.map(StockBalanceDto::from));
    }

    @Transactional(readOnly = true)
    public PageResponse<LedgerEntryDto> listLedger(Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        return PageResponse.from(ledgerRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable).map(LedgerEntryDto::from));
    }

    @Transactional(readOnly = true)
    public List<StockBalanceDto> listLowStock() {
        return balanceRepository.findLowStock(TenantContext.requireTenantId()).stream()
                .map(StockBalanceDto::from).toList();
    }

    @Transactional
    public StockBalanceDto adjustStock(UUID skuId, String sku, UUID locationId, BigDecimal delta,
                                       String lotNumber, LocalDate expiryDate, BigDecimal reorderPoint, String reason) {
        UUID tenantId = TenantContext.requireTenantId();
        String normalizedSku = sku.trim().toUpperCase();

        StockBalanceEntity balance = balanceRepository.findForUpdate(tenantId, skuId, locationId)
                .orElseGet(() -> {
                    StockBalanceEntity created = new StockBalanceEntity();
                    created.setTenantId(tenantId);
                    created.setSkuId(skuId);
                    created.setSku(normalizedSku);
                    created.setLocationId(locationId);
                    return created;
                });

        BigDecimal newOnHand = balance.getOnHandQuantity().add(delta);
        if (newOnHand.compareTo(balance.getReservedQuantity()) < 0) {
            throw new ConflictException("INSUFFICIENT_UNRESERVED_STOCK",
                    "Cannot reduce on-hand below reserved quantity: " + balance.getReservedQuantity());
        }

        balance.setOnHandQuantity(newOnHand);
        if (lotNumber != null) balance.setLotNumber(lotNumber);
        if (expiryDate != null) balance.setExpiryDate(expiryDate);
        if (reorderPoint != null) balance.setReorderPoint(reorderPoint);
        StockBalanceEntity saved = balanceRepository.save(balance);

        InventoryLedgerEntryEntity.MovementType type = delta.compareTo(BigDecimal.ZERO) >= 0
                ? InventoryLedgerEntryEntity.MovementType.ADJUSTMENT_IN
                : InventoryLedgerEntryEntity.MovementType.ADJUSTMENT_OUT;

        recordLedger(tenantId, saved.getId(), skuId, normalizedSku, locationId, type, delta, "ADJUSTMENT", saved.getId().toString(), reason);
        outboxService.enqueue(KafkaTopics.INVENTORY_EVENTS_V1, "InventoryAdjusted", saved.getId(),
                Map.of("skuId", skuId.toString(), "sku", normalizedSku, "locationId", locationId.toString(), "delta", delta));
        auditService.record(tenantId, "BUSINESS", "INVENTORY_ADJUSTED", "STOCK_BALANCE", saved.getId().toString(),
                "SKU=" + normalizedSku + ", delta=" + delta + ", reason=" + reason);

        return StockBalanceDto.from(saved);
    }

    @Transactional
    public TransferDto transferStock(UUID skuId, String sku, UUID fromLocationId, UUID toLocationId, BigDecimal quantity, String reason) {
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("INVALID_QUANTITY", "Transfer quantity must be positive", HttpStatus.BAD_REQUEST);
        }
        if (fromLocationId.equals(toLocationId)) {
            throw new BusinessException("SAME_LOCATION", "Source and destination locations must differ", HttpStatus.BAD_REQUEST);
        }
        UUID tenantId = TenantContext.requireTenantId();
        String normalizedSku = sku.trim().toUpperCase();

        StockBalanceEntity source = balanceRepository.findForUpdate(tenantId, skuId, fromLocationId)
                .orElseThrow(() -> new ConflictException("OUT_OF_STOCK", "No stock at source location"));
        if (source.getAvailableQuantity().compareTo(quantity) < 0) {
            throw new ConflictException("INSUFFICIENT_STOCK",
                    "Insufficient ATP at source location: available=" + source.getAvailableQuantity());
        }

        source.setOnHandQuantity(source.getOnHandQuantity().subtract(quantity));
        StockBalanceEntity savedSource = balanceRepository.save(source);

        StockBalanceEntity dest = balanceRepository.findForUpdate(tenantId, skuId, toLocationId)
                .orElseGet(() -> {
                    StockBalanceEntity created = new StockBalanceEntity();
                    created.setTenantId(tenantId);
                    created.setSkuId(skuId);
                    created.setSku(normalizedSku);
                    created.setLocationId(toLocationId);
                    return created;
                });
        dest.setOnHandQuantity(dest.getOnHandQuantity().add(quantity));
        StockBalanceEntity savedDest = balanceRepository.save(dest);

        InventoryTransferEntity transfer = new InventoryTransferEntity();
        transfer.setTenantId(tenantId);
        transfer.setTransferNumber("TRF-" + System.currentTimeMillis());
        transfer.setSkuId(skuId);
        transfer.setSku(normalizedSku);
        transfer.setFromLocationId(fromLocationId);
        transfer.setToLocationId(toLocationId);
        transfer.setQuantity(quantity);
        InventoryTransferEntity savedTransfer = transferRepository.save(transfer);

        recordLedger(tenantId, savedSource.getId(), skuId, normalizedSku, fromLocationId,
                InventoryLedgerEntryEntity.MovementType.TRANSFER_OUT, quantity.negate(), "TRANSFER", savedTransfer.getTransferNumber(), reason);
        recordLedger(tenantId, savedDest.getId(), skuId, normalizedSku, toLocationId,
                InventoryLedgerEntryEntity.MovementType.TRANSFER_IN, quantity, "TRANSFER", savedTransfer.getTransferNumber(), reason);

        outboxService.enqueue(KafkaTopics.INVENTORY_EVENTS_V1, "InventoryTransferred", savedTransfer.getId(),
                Map.of("transferNumber", savedTransfer.getTransferNumber(), "sku", normalizedSku, "quantity", quantity));
        auditService.record(tenantId, "BUSINESS", "INVENTORY_TRANSFERRED", "TRANSFER", savedTransfer.getId().toString(),
                savedTransfer.getTransferNumber());

        return TransferDto.from(savedTransfer);
    }

    public void recordLedger(UUID tenantId, UUID balanceId, UUID skuId, String sku, UUID locationId,
                             InventoryLedgerEntryEntity.MovementType type, BigDecimal delta,
                             String refType, String refId, String reason) {
        InventoryLedgerEntryEntity entry = new InventoryLedgerEntryEntity();
        entry.setTenantId(tenantId);
        entry.setStockBalanceId(balanceId);
        entry.setSkuId(skuId);
        entry.setSku(sku);
        entry.setLocationId(locationId);
        entry.setMovementType(type);
        entry.setQuantityDelta(delta);
        entry.setReferenceType(refType);
        entry.setReferenceId(refId);
        entry.setReason(reason);
        ledgerRepository.save(entry);
    }

    public record StockBalanceDto(UUID id, UUID skuId, String sku, UUID locationId, String lotNumber,
                                  LocalDate expiryDate, BigDecimal onHandQuantity, BigDecimal reservedQuantity,
                                  BigDecimal availableQuantity, BigDecimal reorderPoint) {
        public static StockBalanceDto from(StockBalanceEntity s) {
            return new StockBalanceDto(s.getId(), s.getSkuId(), s.getSku(), s.getLocationId(), s.getLotNumber(),
                    s.getExpiryDate(), s.getOnHandQuantity(), s.getReservedQuantity(), s.getAvailableQuantity(), s.getReorderPoint());
        }
    }

    public record LedgerEntryDto(UUID id, UUID skuId, String sku, UUID locationId, String movementType,
                                 BigDecimal quantityDelta, String referenceType, String referenceId, String reason, Instant createdAt) {
        public static LedgerEntryDto from(InventoryLedgerEntryEntity e) {
            return new LedgerEntryDto(e.getId(), e.getSkuId(), e.getSku(), e.getLocationId(), e.getMovementType().name(),
                    e.getQuantityDelta(), e.getReferenceType(), e.getReferenceId(), e.getReason(), e.getCreatedAt());
        }
    }

    public record TransferDto(UUID id, String transferNumber, UUID skuId, String sku, UUID fromLocationId,
                              UUID toLocationId, BigDecimal quantity, String status, Instant createdAt) {
        public static TransferDto from(InventoryTransferEntity t) {
            return new TransferDto(t.getId(), t.getTransferNumber(), t.getSkuId(), t.getSku(),
                    t.getFromLocationId(), t.getToLocationId(), t.getQuantity(), t.getStatus().name(), t.getCreatedAt());
        }
    }
}
