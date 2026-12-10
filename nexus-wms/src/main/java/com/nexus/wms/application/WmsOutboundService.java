package com.nexus.wms.application;

import com.nexus.audit.application.AuditService;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.wms.domain.model.PickingWaveEntity;
import com.nexus.wms.domain.repository.PickingWaveRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class WmsOutboundService {

    private final PickingWaveRepository waveRepository;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public WmsOutboundService(PickingWaveRepository waveRepository, OutboxService outboxService, AuditService auditService) {
        this.waveRepository = waveRepository;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<WaveDto> listWaves(Pageable pageable) {
        return PageResponse.from(waveRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable).map(WaveDto::from));
    }

    @Transactional
    public WaveDto createWave(UUID facilityId, String zone, int orderCount) {
        PickingWaveEntity wave = new PickingWaveEntity();
        wave.setTenantId(TenantContext.requireTenantId());
        wave.setWaveNumber("WV-" + System.currentTimeMillis());
        wave.setFacilityId(facilityId);
        wave.setZone(zone != null && !zone.isBlank() ? zone : "Zone A");
        wave.setOrderCount(orderCount);
        return WaveDto.from(waveRepository.save(wave));
    }

    @Transactional
    public WaveDto transitionWave(UUID waveId, PickingWaveEntity.Status nextStatus) {
        UUID tenantId = TenantContext.requireTenantId();
        PickingWaveEntity wave = waveRepository.findByIdAndTenantId(waveId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PickingWave", waveId));

        if (nextStatus == PickingWaveEntity.Status.RELEASED && wave.getStatus() != PickingWaveEntity.Status.PLANNED) {
            throw new BusinessException("INVALID_WAVE_STATE", "Only PLANNED waves can be released", HttpStatus.BAD_REQUEST);
        }

        wave.setStatus(nextStatus);
        if (nextStatus == PickingWaveEntity.Status.RELEASED) {
            wave.setReleasedAt(Instant.now());
        }
        PickingWaveEntity saved = waveRepository.save(wave);

        String eventType = switch (nextStatus) {
            case RELEASED, PICKING -> "PickingStarted";
            case PACKED -> "PackingCompleted";
            case DISPATCHED -> "ShipmentDispatched";
            default -> "PickingCompleted";
        };

        outboxService.enqueue(KafkaTopics.WAREHOUSE_EVENTS_V1, eventType, saved.getId(),
                Map.of("waveNumber", saved.getWaveNumber(), "status", saved.getStatus().name()));
        auditService.record(tenantId, "BUSINESS", "WAVE_" + nextStatus.name(), "PICKING_WAVE", saved.getId().toString(), saved.getWaveNumber());
        return WaveDto.from(saved);
    }

    public record WaveDto(UUID id, String waveNumber, UUID facilityId, String zone, int orderCount, String status, Instant releasedAt) {
        public static WaveDto from(PickingWaveEntity w) {
            return new WaveDto(w.getId(), w.getWaveNumber(), w.getFacilityId(), w.getZone(), w.getOrderCount(), w.getStatus().name(), w.getReleasedAt());
        }
    }
}
