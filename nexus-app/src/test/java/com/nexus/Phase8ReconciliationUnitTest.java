package com.nexus;

import com.nexus.audit.application.AuditService;
import com.nexus.reconciliation.application.ReconciliationService;
import com.nexus.reconciliation.domain.model.SettlementEntity;
import com.nexus.reconciliation.domain.repository.SettlementRepository;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Phase8ReconciliationUnitTest {

    private SettlementRepository repository;
    private OutboxService outboxService;
    private AuditService auditService;
    private ReconciliationService service;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        repository = mock(SettlementRepository.class);
        outboxService = mock(OutboxService.class);
        auditService = mock(AuditService.class);
        service = new ReconciliationService(repository, outboxService, auditService);
        tenantId = UUID.randomUUID();
        TenantContext.set(tenantId, UUID.randomUUID(), "finance@nexus.io", false, UUID.randomUUID());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void zeroVarianceProducesReconciledAndNetAmount() {
        SettlementEntity saved = service.create(
                SettlementEntity.SettlementType.MARKETPLACE,
                "Amazon US",
                new BigDecimal("1000.00"),
                new BigDecimal("120.50"),
                BigDecimal.ZERO,
                "USD");

        assertEquals(new BigDecimal("879.50"), saved.getNetAmount());
        assertEquals(SettlementEntity.Status.RECONCILED, saved.getStatus());
        verify(outboxService).enqueue(
                eq(KafkaTopics.RECONCILIATION_EVENTS_V1),
                eq("SettlementMatched"),
                eq(saved.getId()),
                any());
    }

    @Test
    void nonZeroVarianceProducesDisputedAndExceptionEvent() {
        SettlementEntity saved = service.create(
                SettlementEntity.SettlementType.COD_REMITTANCE,
                "Delhivery",
                new BigDecimal("500.00"),
                new BigDecimal("25.00"),
                new BigDecimal("15.00"),
                "INR");

        assertEquals(new BigDecimal("475.00"), saved.getNetAmount());
        assertEquals(SettlementEntity.Status.DISPUTED, saved.getStatus());
        verify(outboxService).enqueue(
                eq(KafkaTopics.RECONCILIATION_EVENTS_V1),
                eq("ReconciliationExceptionCreated"),
                eq(saved.getId()),
                any());
    }

    @Test
    void approveTransitionsStatusAndRecordsAudit() {
        UUID settlementId = UUID.randomUUID();
        SettlementEntity existing = new SettlementEntity();
        existing.setId(settlementId);
        existing.setTenantId(tenantId);
        existing.setSettlementRef("STL-TEST-1");
        existing.setStatus(SettlementEntity.Status.RECONCILED);
        when(repository.findByIdAndTenantId(settlementId, tenantId)).thenReturn(Optional.of(existing));

        SettlementEntity approved = service.approve(settlementId);

        assertEquals(SettlementEntity.Status.APPROVED, approved.getStatus());
        assertNotNull(approved.getApprovedAt());
        verify(auditService).record(
                eq(tenantId),
                eq("BUSINESS"),
                eq("SETTLEMENT_APPROVED"),
                eq("SETTLEMENT"),
                eq(settlementId.toString()),
                eq("STL-TEST-1"));
    }
}
