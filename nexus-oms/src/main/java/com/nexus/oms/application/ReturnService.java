package com.nexus.oms.application;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.application.InventoryService;
import com.nexus.oms.domain.model.ReturnRequestEntity;
import com.nexus.oms.domain.repository.ReturnRequestRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Service
public class ReturnService {

    private final ReturnRequestRepository returnRepository;
    private final InventoryService inventoryService;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public ReturnService(
            ReturnRequestRepository returnRepository,
            InventoryService inventoryService,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.returnRepository = returnRepository;
        this.inventoryService = inventoryService;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<ReturnRequestEntity> list(Pageable pageable) {
        return PageResponse.from(returnRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable));
    }

    @Transactional
    public ReturnRequestEntity create(UUID orderId, UUID skuId, String sku, UUID locationId,
                                      BigDecimal quantity, BigDecimal refundAmount, String reason) {
        ReturnRequestEntity r = new ReturnRequestEntity();
        r.setTenantId(TenantContext.requireTenantId());
        r.setRmaNumber("RMA-" + System.currentTimeMillis());
        r.setOrderId(orderId);
        r.setSkuId(skuId);
        r.setSku(sku.trim().toUpperCase());
        r.setLocationId(locationId);
        r.setQuantity(quantity);
        r.setRefundAmount(refundAmount != null ? refundAmount : BigDecimal.ZERO);
        r.setReason(reason);
        ReturnRequestEntity saved = returnRepository.save(r);

        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "ReturnRequested", saved.getId(),
                Map.of("rmaNumber", saved.getRmaNumber(), "orderId", orderId.toString()));
        return saved;
    }

    @Transactional
    public ReturnRequestEntity inspectQc(UUID id, boolean passed) {
        ReturnRequestEntity r = returnRepository.findByIdAndTenantId(id, TenantContext.requireTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("ReturnRequest", id));
        r.setStatus(passed ? ReturnRequestEntity.Status.QC_PASSED : ReturnRequestEntity.Status.QC_FAILED);
        ReturnRequestEntity saved = returnRepository.save(r);
        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "ReturnInspected", saved.getId(),
                Map.of("rmaNumber", saved.getRmaNumber(), "passed", passed));
        return saved;
    }

    @Transactional
    public ReturnRequestEntity restockAndRefund(UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        ReturnRequestEntity r = returnRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ReturnRequest", id));
        if (r.getStatus() != ReturnRequestEntity.Status.QC_PASSED) {
            throw new BusinessException("QC_REQUIRED", "Only QC_PASSED returns can be restocked", HttpStatus.BAD_REQUEST);
        }
        inventoryService.adjustStock(r.getSkuId(), r.getSku(), r.getLocationId(), r.getQuantity(),
                null, null, null, "RMA Restock " + r.getRmaNumber());
        r.setStatus(ReturnRequestEntity.Status.RESTOCKED);
        ReturnRequestEntity saved = returnRepository.save(r);

        outboxService.enqueue(KafkaTopics.ORDER_EVENTS_V1, "RefundInitiated", saved.getId(),
                Map.of("rmaNumber", saved.getRmaNumber(), "refundAmount", saved.getRefundAmount()));
        auditService.record(tenantId, "BUSINESS", "RMA_RESTOCKED", "RETURN", id.toString(), saved.getRmaNumber());
        return saved;
    }
}
