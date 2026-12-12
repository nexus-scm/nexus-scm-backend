package com.nexus;

import com.nexus.inventory.api.LotRecallController;
import com.nexus.inventory.domain.model.LotQuarantineEntity;
import com.nexus.inventory.domain.repository.LotQuarantineRepository;
import com.nexus.logistics.api.LogisticsOperationsExtController;
import com.nexus.logistics.domain.model.NdrCaseEntity;
import com.nexus.logistics.domain.repository.FreightInvoiceRepository;
import com.nexus.logistics.domain.repository.NdrCaseRepository;
import com.nexus.logistics.domain.repository.TradeDocRepository;
import com.nexus.oms.api.OmsIntelligenceController;
import com.nexus.oms.domain.model.SourcingRuleEntity;
import com.nexus.oms.domain.repository.ChannelBufferRepository;
import com.nexus.oms.domain.repository.OrderExceptionRepository;
import com.nexus.oms.domain.repository.SourcingRuleRepository;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.wms.api.WmsExecutionController;
import com.nexus.wms.domain.model.CrossDockTaskEntity;
import com.nexus.wms.domain.repository.CrossDockTaskRepository;
import com.nexus.wms.domain.repository.KitWorkOrderRepository;
import com.nexus.wms.domain.repository.ReplenishmentTaskRepository;
import com.nexus.wms.domain.repository.YardDockAppointmentRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Phase12ExtensionsUnitTest {

    private SourcingRuleRepository sourcingRuleRepository;
    private OrderExceptionRepository orderExceptionRepository;
    private OmsIntelligenceController omsController;
    private LotQuarantineRepository lotQuarantineRepository;
    private LotRecallController lotRecallController;
    private CrossDockTaskRepository crossDockTaskRepository;
    private WmsExecutionController wmsExecutionController;
    private NdrCaseRepository ndrCaseRepository;
    private LogisticsOperationsExtController logisticsController;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        sourcingRuleRepository = mock(SourcingRuleRepository.class);
        ChannelBufferRepository bufferRepository = mock(ChannelBufferRepository.class);
        orderExceptionRepository = mock(OrderExceptionRepository.class);
        omsController = new OmsIntelligenceController(sourcingRuleRepository, bufferRepository, orderExceptionRepository);

        lotQuarantineRepository = mock(LotQuarantineRepository.class);
        lotRecallController = new LotRecallController(lotQuarantineRepository);

        crossDockTaskRepository = mock(CrossDockTaskRepository.class);
        wmsExecutionController = new WmsExecutionController(
                mock(YardDockAppointmentRepository.class),
                mock(ReplenishmentTaskRepository.class),
                crossDockTaskRepository,
                mock(KitWorkOrderRepository.class));

        ndrCaseRepository = mock(NdrCaseRepository.class);
        logisticsController = new LogisticsOperationsExtController(
                mock(FreightInvoiceRepository.class),
                ndrCaseRepository,
                mock(TradeDocRepository.class));

        tenantId = UUID.randomUUID();
        TenantContext.set(tenantId, UUID.randomUUID(), "ops@nexus.io", false, UUID.randomUUID());
        when(sourcingRuleRepository.findByTenantIdOrderByPriorityAsc(tenantId)).thenReturn(List.of());
        when(sourcingRuleRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void createSourcingRuleSetsTenantAndSplitPolicy() {
        var req = new OmsIntelligenceController.CreateSourcingRuleRequest(
                1, "P1", "Prime Same-Day", "Amazon Prime", 10, 1);

        var resp = omsController.createRule(req);
        SourcingRuleEntity saved = resp.data();

        assertEquals(tenantId, saved.getTenantId());
        assertEquals("Max 1 Splits · 10% Buffer", saved.getSplitPolicy());
        assertTrue(saved.isActive());
    }

    @Test
    void atpSimulationReturnsRankedCandidates() {
        var req = new OmsIntelligenceController.AtpSimulateRequest("SKU-WH1000XM5", 2, "10012", "Amazon Prime");
        var resp = omsController.simulateAtp(req);
        Map<String, Object> body = resp.data();

        assertEquals("SKU-WH1000XM5", body.get("sku"));
        assertTrue(((List<?>) body.get("candidates")).size() >= 3);
    }

    @Test
    void duplicateLotQuarantineThrowsConflict() {
        LotQuarantineEntity existing = new LotQuarantineEntity();
        existing.setTenantId(tenantId);
        existing.setLotNumber("LOT-26A");
        existing.setSku("SKU-WH1000XM5");
        existing.setQuarantined(true);
        when(lotQuarantineRepository.findByTenantIdAndLotNumberIgnoreCase(tenantId, "LOT-26A"))
                .thenReturn(List.of(existing));

        assertThrows(ConflictException.class, () ->
                lotRecallController.quarantine("LOT-26A", new LotRecallController.QuarantineRequest("SKU-WH1000XM5", "Recall")));
    }

    @Test
    void invalidCrossDockTransitionThrowsConflict() {
        UUID taskId = UUID.randomUUID();
        CrossDockTaskEntity task = new CrossDockTaskEntity();
        task.setId(taskId);
        task.setTenantId(tenantId);
        task.setStatus("TRANSFERRED");
        when(crossDockTaskRepository.findByIdAndTenantId(taskId, tenantId)).thenReturn(Optional.of(task));

        assertThrows(ConflictException.class, () -> wmsExecutionController.executeCrossDock(taskId));
    }

    @Test
    void crossTenantOrderExceptionThrowsResourceNotFound() {
        UUID foreignId = UUID.randomUUID();
        when(orderExceptionRepository.findByIdAndTenantId(foreignId, tenantId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> omsController.routeDropShip(foreignId));
    }

    @Test
    void rtoAlreadyInitiatedThrowsConflict() {
        UUID ndrId = UUID.randomUUID();
        NdrCaseEntity ndr = new NdrCaseEntity();
        ndr.setId(ndrId);
        ndr.setTenantId(tenantId);
        ndr.setAwbNumber("DLV-8849201");
        ndr.setStatus("RTO_INITIATED");
        when(ndrCaseRepository.findByIdAndTenantId(ndrId, tenantId)).thenReturn(Optional.of(ndr));

        assertThrows(ConflictException.class, () -> logisticsController.scheduleReattempt(ndrId));
    }
}
