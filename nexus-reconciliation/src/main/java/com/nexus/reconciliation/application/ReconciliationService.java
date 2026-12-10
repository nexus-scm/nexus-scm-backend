package com.nexus.reconciliation.application;

import com.nexus.audit.application.AuditService;
import com.nexus.reconciliation.domain.model.SettlementEntity;
import com.nexus.reconciliation.domain.repository.SettlementRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class ReconciliationService {

    private final SettlementRepository repository;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public ReconciliationService(SettlementRepository repository, OutboxService outboxService, AuditService auditService) {
        this.repository = repository;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<SettlementEntity> list(Pageable pageable) {
        return PageResponse.from(repository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable));
    }

    @Transactional
    public SettlementEntity create(SettlementEntity.SettlementType type, String partnerName,
                                   BigDecimal grossAmount, BigDecimal feeAmount, BigDecimal varianceAmount, String currency) {
        UUID tenantId = TenantContext.requireTenantId();
        BigDecimal fee = feeAmount != null ? feeAmount : BigDecimal.ZERO;
        BigDecimal variance = varianceAmount != null ? varianceAmount : BigDecimal.ZERO;

        SettlementEntity s = new SettlementEntity();
        s.setTenantId(tenantId);
        s.setSettlementRef("STL-" + System.currentTimeMillis());
        s.setSettlementType(type != null ? type : SettlementEntity.SettlementType.MARKETPLACE);
        s.setPartnerName(partnerName.trim());
        s.setGrossAmount(grossAmount);
        s.setFeeAmount(fee);
        s.setNetAmount(grossAmount.subtract(fee));
        s.setVarianceAmount(variance);
        s.setStatus(variance.compareTo(BigDecimal.ZERO) == 0 ? SettlementEntity.Status.RECONCILED : SettlementEntity.Status.DISPUTED);
        s.setCurrency(currency != null && !currency.isBlank() ? currency : "USD");
        SettlementEntity saved = repository.save(s);

        String eventType = saved.getStatus() == SettlementEntity.Status.DISPUTED
                ? "ReconciliationExceptionCreated"
                : "SettlementMatched";
        outboxService.enqueue(KafkaTopics.RECONCILIATION_EVENTS_V1, eventType, saved.getId(),
                Map.of("settlementRef", saved.getSettlementRef(), "netAmount", saved.getNetAmount(), "variance", variance));
        return saved;
    }

    @Transactional
    public SettlementEntity approve(UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        SettlementEntity s = repository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Settlement", id));
        s.setStatus(SettlementEntity.Status.APPROVED);
        s.setApprovedAt(Instant.now());
        SettlementEntity saved = repository.save(s);

        auditService.record(tenantId, "BUSINESS", "SETTLEMENT_APPROVED", "SETTLEMENT", id.toString(), saved.getSettlementRef());
        return saved;
    }
}
