package com.nexus.logistics.api;

import com.nexus.logistics.domain.model.FreightInvoiceEntity;
import com.nexus.logistics.domain.model.NdrCaseEntity;
import com.nexus.logistics.domain.model.TradeDocEntity;
import com.nexus.logistics.domain.repository.FreightInvoiceRepository;
import com.nexus.logistics.domain.repository.NdrCaseRepository;
import com.nexus.logistics.domain.repository.TradeDocRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/logistics")
public class LogisticsOperationsExtController {

    private final FreightInvoiceRepository freightInvoiceRepository;
    private final NdrCaseRepository ndrCaseRepository;
    private final TradeDocRepository tradeDocRepository;

    public LogisticsOperationsExtController(FreightInvoiceRepository freightInvoiceRepository,
                                            NdrCaseRepository ndrCaseRepository,
                                            TradeDocRepository tradeDocRepository) {
        this.freightInvoiceRepository = freightInvoiceRepository;
        this.ndrCaseRepository = ndrCaseRepository;
        this.tradeDocRepository = tradeDocRepository;
    }

    @GetMapping("/freight-audit")
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "') or hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<FreightInvoiceEntity>> listFreightInvoices() {
        return ApiResponse.ok(freightInvoiceRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/freight-audit/{id}/claim")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    @Transactional
    public ApiResponse<FreightInvoiceEntity> fileFreightClaim(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        FreightInvoiceEntity f = freightInvoiceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("FreightInvoice", id));
        if ("CLAIM_FILED".equals(f.getAuditStatus()) || "APPROVED".equals(f.getAuditStatus())) {
            throw new ConflictException("INVALID_FREIGHT_AUDIT_STATE", "Cannot file claim on freight invoice in status " + f.getAuditStatus());
        }
        f.setAuditStatus("CLAIM_FILED");
        return ApiResponse.ok(freightInvoiceRepository.save(f));
    }

    @PostMapping("/freight-audit/{id}/approve")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_SETTLEMENT_APPROVE + "')")
    @Transactional
    public ApiResponse<FreightInvoiceEntity> approveFreightInvoice(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        FreightInvoiceEntity f = freightInvoiceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("FreightInvoice", id));
        if ("APPROVED".equals(f.getAuditStatus()) || "CLAIM_FILED".equals(f.getAuditStatus())) {
            throw new ConflictException("INVALID_FREIGHT_AUDIT_STATE", "Cannot approve freight invoice in status " + f.getAuditStatus());
        }
        f.setAuditStatus("APPROVED");
        return ApiResponse.ok(freightInvoiceRepository.save(f));
    }

    @GetMapping("/ndr")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<NdrCaseEntity>> listNdr() {
        return ApiResponse.ok(ndrCaseRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/ndr/{id}/reattempt")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<NdrCaseEntity> scheduleReattempt(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        NdrCaseEntity n = ndrCaseRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("NdrCase", id));
        if ("RTO_INITIATED".equals(n.getStatus())) {
            throw new ConflictException("NDR_RTO_ALREADY_INITIATED", "Cannot schedule re-attempt after RTO has been initiated for " + n.getAwbNumber());
        }
        n.setStatus("REATTEMPT_SCHEDULED");
        n.setAttempts(n.getAttempts() + 1);
        return ApiResponse.ok(ndrCaseRepository.save(n));
    }

    @PostMapping("/ndr/{id}/rto")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<NdrCaseEntity> convertToRto(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        NdrCaseEntity n = ndrCaseRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("NdrCase", id));
        if ("RTO_INITIATED".equals(n.getStatus())) {
            throw new ConflictException("NDR_RTO_ALREADY_INITIATED", "RTO is already initiated for " + n.getAwbNumber());
        }
        n.setStatus("RTO_INITIATED");
        return ApiResponse.ok(ndrCaseRepository.save(n));
    }

    @GetMapping("/trade-docs")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<TradeDocEntity>> listTradeDocs() {
        return ApiResponse.ok(tradeDocRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/trade-docs/{id}/ewaybill")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<TradeDocEntity> generateEwaybill(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        TradeDocEntity td = tradeDocRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("TradeDoc", id));
        if ("CLEARED".equals(td.getStatus())) {
            throw new ConflictException("EWAYBILL_ALREADY_GENERATED", "E-Waybill already generated (" + td.getEwaybillNumber() + ")");
        }
        td.setEwaybillNumber("EWB-" + (System.currentTimeMillis() % 100000000));
        td.setStatus("CLEARED");
        return ApiResponse.ok(tradeDocRepository.save(td));
    }
}
