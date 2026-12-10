package com.nexus.logistics.application;

import com.nexus.logistics.domain.model.CarrierEntity;
import com.nexus.logistics.domain.model.ShipmentEntity;
import com.nexus.logistics.domain.repository.CarrierRepository;
import com.nexus.logistics.domain.repository.ShipmentRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class LogisticsService {

    private final CarrierRepository carrierRepository;
    private final ShipmentRepository shipmentRepository;
    private final OutboxService outboxService;

    public LogisticsService(CarrierRepository carrierRepository, ShipmentRepository shipmentRepository, OutboxService outboxService) {
        this.carrierRepository = carrierRepository;
        this.shipmentRepository = shipmentRepository;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public List<CarrierDto> listCarriers() {
        return carrierRepository.findByTenantIdOrderByNameAsc(TenantContext.requireTenantId()).stream().map(CarrierDto::from).toList();
    }

    @Transactional
    public CarrierDto createCarrier(String code, String name, String serviceLevel) {
        UUID tenantId = TenantContext.requireTenantId();
        if (carrierRepository.existsByTenantIdAndCodeIgnoreCase(tenantId, code)) {
            throw new ConflictException("CARRIER_EXISTS", "Carrier code already exists: " + code);
        }
        CarrierEntity c = new CarrierEntity();
        c.setTenantId(tenantId);
        c.setCode(code.trim().toUpperCase());
        c.setName(name.trim());
        c.setServiceLevel(serviceLevel != null && !serviceLevel.isBlank() ? serviceLevel : "STANDARD");
        return CarrierDto.from(carrierRepository.save(c));
    }

    @Transactional(readOnly = true)
    public PageResponse<ShipmentDto> listShipments(Pageable pageable) {
        return PageResponse.from(shipmentRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId(), pageable).map(ShipmentDto::from));
    }

    @Transactional
    public ShipmentDto createShipment(UUID orderId, UUID carrierId, String awbNumber, String manifestNumber, boolean reversePickup) {
        ShipmentEntity s = new ShipmentEntity();
        s.setTenantId(TenantContext.requireTenantId());
        s.setOrderId(orderId);
        s.setCarrierId(carrierId);
        s.setAwbNumber(awbNumber != null && !awbNumber.isBlank() ? awbNumber.trim().toUpperCase() : "AWB-" + System.currentTimeMillis());
        s.setManifestNumber(manifestNumber);
        s.setReversePickup(reversePickup);
        ShipmentEntity saved = shipmentRepository.save(s);

        outboxService.enqueue(KafkaTopics.LOGISTICS_EVENTS_V1, "ShipmentCreated", saved.getId(),
                Map.of("orderId", orderId.toString(), "awbNumber", saved.getAwbNumber()));
        return ShipmentDto.from(saved);
    }

    @Transactional
    public ShipmentDto updateStatus(UUID id, ShipmentEntity.Status status, String ndrReason) {
        ShipmentEntity s = shipmentRepository.findByIdAndTenantId(id, TenantContext.requireTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", id));
        s.setStatus(status);
        if (ndrReason != null) s.setNdrReason(ndrReason);
        ShipmentEntity saved = shipmentRepository.save(s);

        String eventType = switch (status) {
            case IN_TRANSIT, MANIFESTED -> "ShipmentDispatched";
            case NDR_EXCEPTION -> "DeliveryFailed";
            default -> "DeliveryUpdated";
        };
        outboxService.enqueue(KafkaTopics.LOGISTICS_EVENTS_V1, eventType, saved.getId(),
                Map.of("awbNumber", saved.getAwbNumber(), "status", saved.getStatus().name()));
        return ShipmentDto.from(saved);
    }

    public record CarrierDto(UUID id, String code, String name, String serviceLevel, boolean active) {
        public static CarrierDto from(CarrierEntity c) {
            return new CarrierDto(c.getId(), c.getCode(), c.getName(), c.getServiceLevel(), c.isActive());
        }
    }

    public record ShipmentDto(UUID id, UUID orderId, UUID carrierId, String awbNumber, String manifestNumber,
                              String status, String ndrReason, boolean reversePickup, Instant createdAt) {
        public static ShipmentDto from(ShipmentEntity s) {
            return new ShipmentDto(s.getId(), s.getOrderId(), s.getCarrierId(), s.getAwbNumber(), s.getManifestNumber(),
                    s.getStatus().name(), s.getNdrReason(), s.isReversePickup(), s.getCreatedAt());
        }
    }
}
