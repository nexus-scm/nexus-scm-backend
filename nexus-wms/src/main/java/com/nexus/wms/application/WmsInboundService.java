package com.nexus.wms.application;

import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.wms.domain.model.GoodsReceiptEntity;
import com.nexus.wms.domain.repository.GoodsReceiptRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class WmsInboundService {

    private final GoodsReceiptRepository grnRepository;
    private final OutboxService outboxService;

    public WmsInboundService(GoodsReceiptRepository grnRepository, OutboxService outboxService) {
        this.grnRepository = grnRepository;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public PageResponse<GrnDto> listGrns(Pageable pageable) {
        return PageResponse.from(grnRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable).map(GrnDto::from));
    }

    @Transactional
    public GrnDto createGrn(UUID facilityId, String poNumber, String sku, BigDecimal receivedQty) {
        GoodsReceiptEntity grn = new GoodsReceiptEntity();
        grn.setTenantId(TenantContext.requireTenantId());
        grn.setGrnNumber("GRN-" + System.currentTimeMillis());
        grn.setPoNumber(poNumber);
        grn.setFacilityId(facilityId);
        grn.setSku(sku.trim().toUpperCase());
        grn.setReceivedQty(receivedQty);
        return GrnDto.from(grnRepository.save(grn));
    }

    @Transactional
    public GrnDto completePutaway(UUID grnId, String putawayBin) {
        UUID tenantId = TenantContext.requireTenantId();
        GoodsReceiptEntity grn = grnRepository.findByIdAndTenantId(grnId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("GoodsReceipt", grnId));
        grn.setPutawayBin(putawayBin.trim().toUpperCase());
        grn.setStatus(GoodsReceiptEntity.Status.PUTAWAY_COMPLETED);
        GoodsReceiptEntity saved = grnRepository.save(grn);

        outboxService.enqueue(KafkaTopics.WAREHOUSE_EVENTS_V1, "PutawayCompleted", saved.getId(),
                Map.of("grnNumber", saved.getGrnNumber(), "bin", saved.getPutawayBin(), "sku", saved.getSku()));
        return GrnDto.from(saved);
    }

    public record GrnDto(UUID id, String grnNumber, String poNumber, UUID facilityId, String sku,
                         BigDecimal receivedQty, String putawayBin, String status, Instant createdAt) {
        public static GrnDto from(GoodsReceiptEntity g) {
            return new GrnDto(g.getId(), g.getGrnNumber(), g.getPoNumber(), g.getFacilityId(),
                    g.getSku(), g.getReceivedQty(), g.getPutawayBin(), g.getStatus().name(), g.getCreatedAt());
        }
    }
}
