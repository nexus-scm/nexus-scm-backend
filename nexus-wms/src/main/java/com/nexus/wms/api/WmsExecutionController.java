package com.nexus.wms.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.wms.domain.model.CrossDockTaskEntity;
import com.nexus.wms.domain.model.KitWorkOrderEntity;
import com.nexus.wms.domain.model.ReplenishmentTaskEntity;
import com.nexus.wms.domain.model.YardDockAppointmentEntity;
import com.nexus.wms.domain.repository.CrossDockTaskRepository;
import com.nexus.wms.domain.repository.KitWorkOrderRepository;
import com.nexus.wms.domain.repository.ReplenishmentTaskRepository;
import com.nexus.wms.domain.repository.YardDockAppointmentRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/wms")
public class WmsExecutionController {

    private final YardDockAppointmentRepository yardDockRepository;
    private final ReplenishmentTaskRepository replenRepository;
    private final CrossDockTaskRepository crossDockRepository;
    private final KitWorkOrderRepository kitRepository;

    public WmsExecutionController(YardDockAppointmentRepository yardDockRepository,
                                  ReplenishmentTaskRepository replenRepository,
                                  CrossDockTaskRepository crossDockRepository,
                                  KitWorkOrderRepository kitRepository) {
        this.yardDockRepository = yardDockRepository;
        this.replenRepository = replenRepository;
        this.crossDockRepository = crossDockRepository;
        this.kitRepository = kitRepository;
    }

    @GetMapping("/yard-dock")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "') or hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<YardDockAppointmentEntity>> listYardDock() {
        return ApiResponse.ok(yardDockRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/yard-dock")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional
    public ApiResponse<YardDockAppointmentEntity> checkInTrailer(@Valid @RequestBody TrailerCheckInRequest req) {
        YardDockAppointmentEntity entity = new YardDockAppointmentEntity();
        entity.setTenantId(TenantContext.requireTenantId());
        entity.setDoorCode(req.doorCode() != null && !req.doorCode().isBlank() ? req.doorCode().trim().toUpperCase() : "YARD-A1");
        entity.setTrailerCarrier(req.trailerCarrier().trim());
        entity.setDirectionRef(req.directionRef().trim());
        entity.setStatus("YARD_WAITING");
        return ApiResponse.ok(yardDockRepository.save(entity));
    }

    @PostMapping("/yard-dock/{id}/assign-door")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_APPROVE + "')")
    @Transactional
    public ApiResponse<YardDockAppointmentEntity> assignDoor(@PathVariable UUID id, @Valid @RequestBody AssignDoorRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        YardDockAppointmentEntity entity = yardDockRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("YardDockAppointment", id));
        if (!"YARD_WAITING".equals(entity.getStatus())) {
            throw new ConflictException("INVALID_YARD_STATE", "Trailer is not in YARD_WAITING state (current: " + entity.getStatus() + ")");
        }
        entity.setDoorCode(req.doorCode().trim().toUpperCase());
        entity.setStatus("UNLOADING");
        return ApiResponse.ok(yardDockRepository.save(entity));
    }

    @GetMapping("/replenishment")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ReplenishmentTaskEntity>> listReplenishment() {
        return ApiResponse.ok(replenRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/replenishment/{id}/release")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional
    public ApiResponse<ReplenishmentTaskEntity> releaseReplenishment(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        ReplenishmentTaskEntity t = replenRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ReplenishmentTask", id));
        if (!"QUEUED".equals(t.getStatus())) {
            throw new ConflictException("INVALID_REPLENISHMENT_STATE", "Replenishment task is already " + t.getStatus());
        }
        t.setStatus("RELEASED");
        return ApiResponse.ok(replenRepository.save(t));
    }

    @GetMapping("/cross-dock")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<CrossDockTaskEntity>> listCrossDock() {
        return ApiResponse.ok(crossDockRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/cross-dock/{id}/execute")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional
    public ApiResponse<CrossDockTaskEntity> executeCrossDock(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        CrossDockTaskEntity xd = crossDockRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("CrossDockTask", id));
        if (!"READY_FOR_TRANSFER".equals(xd.getStatus())) {
            throw new ConflictException("INVALID_CROSSDOCK_STATE", "Cross-dock task is already " + xd.getStatus());
        }
        xd.setStatus("TRANSFERRED");
        return ApiResponse.ok(crossDockRepository.save(xd));
    }

    @GetMapping("/kitting")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<KitWorkOrderEntity>> listKitting() {
        return ApiResponse.ok(kitRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/kitting")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional
    public ApiResponse<KitWorkOrderEntity> createKitOrder(@Valid @RequestBody CreateKitRequest req) {
        KitWorkOrderEntity k = new KitWorkOrderEntity();
        k.setTenantId(TenantContext.requireTenantId());
        k.setWorkOrderNo("VAS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        k.setKitSku(req.kitSku().trim().toUpperCase());
        k.setComponentsDesc(req.componentsDesc() != null && !req.componentsDesc().isBlank() ? req.componentsDesc().trim() : "Standard Kit BOM");
        k.setTargetQty(req.targetQty());
        k.setVasType(req.vasType() != null && !req.vasType().isBlank() ? req.vasType().trim() : "Kitting + Label");
        return ApiResponse.ok(kitRepository.save(k));
    }

    @PostMapping("/kitting/{id}/complete")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "')")
    @Transactional
    public ApiResponse<KitWorkOrderEntity> completeKitOrder(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        KitWorkOrderEntity k = kitRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("KitWorkOrder", id));
        if ("COMPLETED".equals(k.getStatus())) {
            throw new ConflictException("KIT_ALREADY_COMPLETED", "Kit work order " + k.getWorkOrderNo() + " is already completed");
        }
        k.setCompletedQty(k.getTargetQty());
        k.setStatus("COMPLETED");
        return ApiResponse.ok(kitRepository.save(k));
    }

    public record TrailerCheckInRequest(String doorCode, @NotBlank String trailerCarrier, @NotBlank String directionRef) {}
    public record AssignDoorRequest(@NotBlank String doorCode) {}
    public record CreateKitRequest(@NotBlank String kitSku, String componentsDesc, @Min(1) int targetQty, String vasType) {}
}
