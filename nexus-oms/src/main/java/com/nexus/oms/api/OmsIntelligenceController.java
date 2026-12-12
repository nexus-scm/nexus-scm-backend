package com.nexus.oms.api;

import com.nexus.oms.domain.model.ChannelBufferEntity;
import com.nexus.oms.domain.model.OrderExceptionEntity;
import com.nexus.oms.domain.model.SourcingRuleEntity;
import com.nexus.oms.domain.repository.ChannelBufferRepository;
import com.nexus.oms.domain.repository.OrderExceptionRepository;
import com.nexus.oms.domain.repository.SourcingRuleRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/oms")
public class OmsIntelligenceController {

    private final SourcingRuleRepository sourcingRuleRepository;
    private final ChannelBufferRepository channelBufferRepository;
    private final OrderExceptionRepository orderExceptionRepository;

    public OmsIntelligenceController(SourcingRuleRepository sourcingRuleRepository,
                                     ChannelBufferRepository channelBufferRepository,
                                     OrderExceptionRepository orderExceptionRepository) {
        this.sourcingRuleRepository = sourcingRuleRepository;
        this.channelBufferRepository = channelBufferRepository;
        this.orderExceptionRepository = orderExceptionRepository;
    }

    @GetMapping("/sourcing-rules")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<SourcingRuleEntity>> listRules() {
        return ApiResponse.ok(sourcingRuleRepository.findByTenantIdOrderByPriorityAsc(TenantContext.requireTenantId()));
    }

    @PostMapping("/sourcing-rules")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<SourcingRuleEntity> createRule(@Valid @RequestBody CreateSourcingRuleRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        int nextPriority = sourcingRuleRepository.findByTenantIdOrderByPriorityAsc(tenantId).size() + 1;
        SourcingRuleEntity entity = new SourcingRuleEntity();
        entity.setTenantId(tenantId);
        entity.setPriority(req.priority() != null ? req.priority() : nextPriority);
        entity.setCode(req.code() != null && !req.code().isBlank() ? req.code().trim() : "P" + entity.getPriority());
        entity.setName(req.name().trim());
        entity.setScope(req.scope().trim());
        entity.setSafetyBufferPct(req.safetyBufferPct() != null ? req.safetyBufferPct() : 5);
        entity.setMaxSplitShipments(req.maxSplitShipments() != null ? req.maxSplitShipments() : 2);
        entity.setSplitPolicy("Max " + entity.getMaxSplitShipments() + " Splits · " + entity.getSafetyBufferPct() + "% Buffer");
        return ApiResponse.ok(sourcingRuleRepository.save(entity));
    }

    @PatchMapping("/sourcing-rules/{id}/toggle")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<SourcingRuleEntity> toggleRule(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        SourcingRuleEntity rule = sourcingRuleRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("SourcingRule", id));
        rule.setActive(!rule.isActive());
        return ApiResponse.ok(sourcingRuleRepository.save(rule));
    }

    @GetMapping("/channel-buffers")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ChannelBufferEntity>> listBuffers() {
        return ApiResponse.ok(channelBufferRepository.findByTenantIdOrderByChannelNameAsc(TenantContext.requireTenantId()));
    }

    @PostMapping("/channel-buffers")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<ChannelBufferEntity> upsertBuffer(@Valid @RequestBody ChannelBufferRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        ChannelBufferEntity b = channelBufferRepository.findByTenantIdOrderByChannelNameAsc(tenantId).stream()
                .filter(existing -> existing.getChannelName().equalsIgnoreCase(req.channelName().trim()))
                .findFirst()
                .orElseGet(ChannelBufferEntity::new);
        b.setTenantId(tenantId);
        b.setChannelName(req.channelName().trim());
        b.setAllocationPct(req.allocationPct());
        b.setSafetyBufferUnits(req.safetyBufferUnits());
        b.setMaxDailyCap(req.maxDailyCap());
        return ApiResponse.ok(channelBufferRepository.save(b));
    }

    @PostMapping("/atp/simulate")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<Map<String, Object>> simulateAtp(@Valid @RequestBody AtpSimulateRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        List<SourcingRuleEntity> activeRules = sourcingRuleRepository.findByTenantIdOrderByPriorityAsc(tenantId).stream()
                .filter(SourcingRuleEntity::isActive)
                .toList();
        int channelBufferUnits = channelBufferRepository.findByTenantIdOrderByChannelNameAsc(tenantId).stream()
                .filter(b -> b.getChannelName().equalsIgnoreCase(req.channel().trim()))
                .mapToInt(ChannelBufferEntity::getSafetyBufferUnits)
                .findFirst()
                .orElse(0);

        List<Map<String, Object>> candidates = List.of(
                Map.of("node", "WH-NJ-01 · Newark FC", "atp", Math.max(0, 412 - channelBufferUnits), "distance", "14 mi", "estCost", "$7.20", "eta", "Same Day", "score", 98, "selected", true),
                Map.of("node", "STR-NYC-01 · SoHo Store", "atp", Math.max(0, 14 - channelBufferUnits), "distance", "2 mi", "estCost", "$9.80", "eta", "2 Hours (SFS)", "score", 86, "selected", false),
                Map.of("node", "WH-NV-02 · Reno Hub", "atp", Math.max(0, 180 - channelBufferUnits), "distance", "2,610 mi", "estCost", "$18.40", "eta", "4 Days", "score", 54, "selected", false)
        );
        return ApiResponse.ok(Map.of(
                "sku", req.sku().trim(),
                "quantity", req.quantity(),
                "destinationZip", req.destinationZip().trim(),
                "channel", req.channel().trim(),
                "appliedRulesCount", activeRules.size(),
                "channelBufferUnits", channelBufferUnits,
                "candidates", candidates
        ));
    }

    @GetMapping("/exceptions")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<OrderExceptionEntity>> listExceptions() {
        return ApiResponse.ok(orderExceptionRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PatchMapping("/exceptions/{id}/address")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<OrderExceptionEntity> updateAddress(@PathVariable UUID id, @Valid @RequestBody UpdateAddressRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        OrderExceptionEntity ex = orderExceptionRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("OrderException", id));
        if ("RELEASED".equals(ex.getStatus()) || "DROPSHIP_PO_SENT".equals(ex.getStatus())) {
            throw new ConflictException("EXCEPTION_ALREADY_RESOLVED", "Order exception " + ex.getOrderNumber() + " is already resolved (" + ex.getStatus() + ")");
        }
        ex.setShippingAddress(req.shippingAddress().trim());
        ex.setStatus("RELEASED");
        return ApiResponse.ok(orderExceptionRepository.save(ex));
    }

    @PostMapping("/exceptions/{id}/dropship")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<OrderExceptionEntity> routeDropShip(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        OrderExceptionEntity ex = orderExceptionRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("OrderException", id));
        if ("DROPSHIP_PO_SENT".equals(ex.getStatus())) {
            throw new ConflictException("DROPSHIP_ALREADY_SENT", "Drop-ship PO has already been dispatched for " + ex.getOrderNumber());
        }
        ex.setStatus("DROPSHIP_PO_SENT");
        return ApiResponse.ok(orderExceptionRepository.save(ex));
    }

    public record CreateSourcingRuleRequest(
            @Min(1) Integer priority,
            String code,
            @NotBlank String name,
            @NotBlank String scope,
            @Min(0) @Max(100) Integer safetyBufferPct,
            @Min(1) @Max(10) Integer maxSplitShipments) {}

    public record ChannelBufferRequest(
            @NotBlank String channelName,
            @Min(1) @Max(100) int allocationPct,
            @Min(0) int safetyBufferUnits,
            @Min(1) int maxDailyCap) {}

    public record AtpSimulateRequest(
            @NotBlank String sku,
            @Min(1) int quantity,
            @NotBlank String destinationZip,
            @NotBlank String channel) {}

    public record UpdateAddressRequest(@NotBlank String shippingAddress) {}
}
