package com.nexus.wms.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.wms.domain.model.ScanDeviceEntity;
import com.nexus.wms.domain.model.ScanEventEntity;
import com.nexus.wms.domain.repository.ScanDeviceRepository;
import com.nexus.wms.domain.repository.ScanEventRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/scanning")
public class ScanningController {

    private final ScanEventRepository scanEventRepository;
    private final ScanDeviceRepository scanDeviceRepository;

    public ScanningController(ScanEventRepository scanEventRepository, ScanDeviceRepository scanDeviceRepository) {
        this.scanEventRepository = scanEventRepository;
        this.scanDeviceRepository = scanDeviceRepository;
    }

    @GetMapping("/events")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "') or hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ScanEventEntity>> listEvents() {
        return ApiResponse.ok(scanEventRepository.findTop50ByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/events")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "') or hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional
    public ApiResponse<ScanEventEntity> recordScan(@Valid @RequestBody RecordScanRequest req) {
        ScanEventEntity e = new ScanEventEntity();
        e.setTenantId(TenantContext.requireTenantId());
        e.setBarcode(req.barcode().trim());
        e.setWorkflowMode(req.workflowMode() != null && !req.workflowMode().isBlank() ? req.workflowMode().trim().toUpperCase() : "WORKSTATION");
        e.setSku(req.sku());
        e.setLocationCode(req.locationCode());
        e.setDeviceCode(req.deviceCode());
        e.setStatus("VERIFIED");
        return ApiResponse.ok(scanEventRepository.save(e));
    }

    @GetMapping("/devices")
    @PreAuthorize("hasAuthority('" + Permissions.WAREHOUSE_PICKING_EXECUTE + "') or hasAuthority('" + Permissions.WAREHOUSE_RECEIVING_CREATE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ScanDeviceEntity>> listDevices() {
        return ApiResponse.ok(scanDeviceRepository.findByTenantIdOrderByDeviceCodeAsc(TenantContext.requireTenantId()));
    }

    @PostMapping("/devices")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    @Transactional
    public ApiResponse<ScanDeviceEntity> pairDevice(@Valid @RequestBody PairDeviceRequest req) {
        ScanDeviceEntity d = new ScanDeviceEntity();
        d.setTenantId(TenantContext.requireTenantId());
        d.setDeviceCode("SCN-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        d.setModel(req.model().trim());
        d.setWarehouseCode(req.warehouseCode() != null && !req.warehouseCode().isBlank() ? req.warehouseCode().trim().toUpperCase() : "WH-NJ-01");
        return ApiResponse.ok(scanDeviceRepository.save(d));
    }

    @PatchMapping("/devices/{id}")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    @Transactional
    public ApiResponse<ScanDeviceEntity> updateDevice(@PathVariable UUID id, @RequestBody UpdateDeviceRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        ScanDeviceEntity d = scanDeviceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ScanDevice", id));
        if (req.autoEnter() != null) d.setAutoEnter(req.autoEnter());
        if (req.beepVolume() != null && !req.beepVolume().isBlank()) d.setBeepVolume(req.beepVolume().trim());
        return ApiResponse.ok(scanDeviceRepository.save(d));
    }

    public record RecordScanRequest(@NotBlank String barcode, String workflowMode, String sku, String locationCode, String deviceCode) {}
    public record PairDeviceRequest(@NotBlank String model, String warehouseCode) {}
    public record UpdateDeviceRequest(Boolean autoEnter, String beepVolume) {}
}
