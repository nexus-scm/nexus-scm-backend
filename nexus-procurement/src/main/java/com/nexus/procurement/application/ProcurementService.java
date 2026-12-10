package com.nexus.procurement.application;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.application.InventoryService;
import com.nexus.procurement.domain.model.PurchaseOrderEntity;
import com.nexus.procurement.domain.model.PurchaseOrderItemEntity;
import com.nexus.procurement.domain.model.SupplierEntity;
import com.nexus.procurement.domain.repository.PurchaseOrderRepository;
import com.nexus.procurement.domain.repository.SupplierRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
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
public class ProcurementService {

    private final SupplierRepository supplierRepository;
    private final PurchaseOrderRepository poRepository;
    private final InventoryService inventoryService;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public ProcurementService(
            SupplierRepository supplierRepository,
            PurchaseOrderRepository poRepository,
            InventoryService inventoryService,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.supplierRepository = supplierRepository;
        this.poRepository = poRepository;
        this.inventoryService = inventoryService;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<SupplierDto> listSuppliers(Pageable pageable) {
        return PageResponse.from(supplierRepository.findByTenantIdOrderByNameAsc(TenantContext.requireTenantId(), pageable).map(SupplierDto::from));
    }

    @Transactional
    public SupplierDto createSupplier(String code, String name, String email, int leadTimeDays) {
        UUID tenantId = TenantContext.requireTenantId();
        if (supplierRepository.existsByTenantIdAndCodeIgnoreCase(tenantId, code)) {
            throw new ConflictException("SUPPLIER_EXISTS", "Supplier code already exists: " + code);
        }
        SupplierEntity s = new SupplierEntity();
        s.setTenantId(tenantId);
        s.setCode(code.trim().toUpperCase());
        s.setName(name.trim());
        s.setEmail(email);
        s.setLeadTimeDays(leadTimeDays > 0 ? leadTimeDays : 7);
        return SupplierDto.from(supplierRepository.save(s));
    }

    @Transactional(readOnly = true)
    public PageResponse<PurchaseOrderDto> listPurchaseOrders(Pageable pageable) {
        return PageResponse.from(poRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable).map(PurchaseOrderDto::from));
    }

    @Transactional
    public PurchaseOrderDto createPurchaseOrder(UUID supplierId, UUID locationId, String currency,
                                                LocalDate expectedDelivery, List<PoLineInput> lines) {
        UUID tenantId = TenantContext.requireTenantId();
        SupplierEntity supplier = supplierRepository.findByIdAndTenantId(supplierId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier", supplierId));

        PurchaseOrderEntity po = new PurchaseOrderEntity();
        po.setTenantId(tenantId);
        po.setPoNumber("PO-" + System.currentTimeMillis());
        po.setSupplierId(supplier.getId());
        po.setSupplierName(supplier.getName());
        po.setLocationId(locationId);
        po.setCurrency(currency != null && !currency.isBlank() ? currency : "USD");
        po.setExpectedDelivery(expectedDelivery);

        BigDecimal total = BigDecimal.ZERO;
        for (PoLineInput line : lines) {
            PurchaseOrderItemEntity item = new PurchaseOrderItemEntity();
            item.setSkuId(line.skuId());
            item.setSku(line.sku().trim().toUpperCase());
            item.setProductName(line.productName().trim());
            item.setOrderedQty(line.orderedQty());
            item.setUnitCost(line.unitCost());
            po.addItem(item);
            total = total.add(line.unitCost().multiply(line.orderedQty()));
        }
        po.setTotalAmount(total);
        PurchaseOrderEntity saved = poRepository.save(po);

        outboxService.enqueue(KafkaTopics.PROCUREMENT_EVENTS_V1, "PurchaseOrderCreated", saved.getId(),
                Map.of("poNumber", saved.getPoNumber(), "supplierId", supplierId.toString(), "total", total));
        auditService.record(tenantId, "BUSINESS", "PO_CREATED", "PURCHASE_ORDER", saved.getId().toString(), saved.getPoNumber());
        return PurchaseOrderDto.from(saved);
    }

    @Transactional
    public PurchaseOrderDto approve(UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        PurchaseOrderEntity po = poRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", id));
        po.setStatus(PurchaseOrderEntity.Status.APPROVED);
        PurchaseOrderEntity saved = poRepository.save(po);
        auditService.record(tenantId, "BUSINESS", "PO_APPROVED", "PURCHASE_ORDER", id.toString(), saved.getPoNumber());
        return PurchaseOrderDto.from(saved);
    }

    @Transactional
    public PurchaseOrderDto receiveGoods(UUID id, String sku, BigDecimal receivedQty) {
        UUID tenantId = TenantContext.requireTenantId();
        PurchaseOrderEntity po = poRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", id));
        if (po.getStatus() != PurchaseOrderEntity.Status.APPROVED
                && po.getStatus() != PurchaseOrderEntity.Status.PARTIALLY_RECEIVED) {
            throw new BusinessException("INVALID_PO_STATUS", "PO must be APPROVED before receiving", HttpStatus.BAD_REQUEST);
        }

        String normalizedSku = sku.trim().toUpperCase();
        PurchaseOrderItemEntity target = po.getItems().stream()
                .filter(i -> i.getSku().equals(normalizedSku))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("PO Item", normalizedSku));

        target.setReceivedQty(target.getReceivedQty().add(receivedQty));
        inventoryService.adjustStock(target.getSkuId(), normalizedSku, po.getLocationId(), receivedQty,
                null, null, null, "PO Receipt " + po.getPoNumber());

        boolean allReceived = po.getItems().stream().allMatch(i -> i.getReceivedQty().compareTo(i.getOrderedQty()) >= 0);
        po.setStatus(allReceived ? PurchaseOrderEntity.Status.RECEIVED : PurchaseOrderEntity.Status.PARTIALLY_RECEIVED);
        PurchaseOrderEntity saved = poRepository.save(po);

        outboxService.enqueue(KafkaTopics.PROCUREMENT_EVENTS_V1, "GoodsReceived", saved.getId(),
                Map.of("poNumber", saved.getPoNumber(), "sku", normalizedSku, "receivedQty", receivedQty));
        return PurchaseOrderDto.from(saved);
    }

    @Transactional
    public PurchaseOrderDto threeWayMatch(UUID id, String invoiceNumber, BigDecimal invoiceAmount) {
        UUID tenantId = TenantContext.requireTenantId();
        PurchaseOrderEntity po = poRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", id));
        if (po.getStatus() != PurchaseOrderEntity.Status.RECEIVED) {
            throw new BusinessException("PO_NOT_RECEIVED", "Three-way match requires full goods receipt", HttpStatus.BAD_REQUEST);
        }
        if (po.getTotalAmount().compareTo(invoiceAmount) != 0) {
            throw new BusinessException("INVOICE_MISMATCH",
                    "Invoice amount " + invoiceAmount + " does not match PO total " + po.getTotalAmount(), HttpStatus.BAD_REQUEST);
        }
        po.setInvoiceNumber(invoiceNumber);
        po.setInvoiceAmount(invoiceAmount);
        po.setStatus(PurchaseOrderEntity.Status.INVOICE_MATCHED);
        PurchaseOrderEntity saved = poRepository.save(po);
        auditService.record(tenantId, "BUSINESS", "PO_INVOICE_MATCHED", "PURCHASE_ORDER", id.toString(), invoiceNumber);
        return PurchaseOrderDto.from(saved);
    }

    public record PoLineInput(UUID skuId, String sku, String productName, BigDecimal orderedQty, BigDecimal unitCost) {}
    public record SupplierDto(UUID id, String code, String name, String email, int leadTimeDays, BigDecimal onTimeRate, BigDecimal qualityScore, String status) {
        public static SupplierDto from(SupplierEntity s) {
            return new SupplierDto(s.getId(), s.getCode(), s.getName(), s.getEmail(), s.getLeadTimeDays(), s.getOnTimeRate(), s.getQualityScore(), s.getStatus().name());
        }
    }
    public record PoItemDto(UUID id, UUID skuId, String sku, String productName, BigDecimal orderedQty, BigDecimal receivedQty, BigDecimal unitCost) {
        public static PoItemDto from(PurchaseOrderItemEntity i) {
            return new PoItemDto(i.getId(), i.getSkuId(), i.getSku(), i.getProductName(), i.getOrderedQty(), i.getReceivedQty(), i.getUnitCost());
        }
    }
    public record PurchaseOrderDto(UUID id, String poNumber, UUID supplierId, String supplierName, UUID locationId,
                                   String status, BigDecimal totalAmount, String currency, LocalDate expectedDelivery,
                                   String invoiceNumber, BigDecimal invoiceAmount, List<PoItemDto> items, Instant createdAt) {
        public static PurchaseOrderDto from(PurchaseOrderEntity p) {
            return new PurchaseOrderDto(p.getId(), p.getPoNumber(), p.getSupplierId(), p.getSupplierName(), p.getLocationId(),
                    p.getStatus().name(), p.getTotalAmount(), p.getCurrency(), p.getExpectedDelivery(), p.getInvoiceNumber(),
                    p.getInvoiceAmount(), p.getItems().stream().map(PoItemDto::from).toList(), p.getCreatedAt());
        }
    }
}
