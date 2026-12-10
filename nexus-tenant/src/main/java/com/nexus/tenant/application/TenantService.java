package com.nexus.tenant.application;

import com.nexus.audit.application.AuditService;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.subscription.application.EntitlementService;
import com.nexus.tenant.domain.model.TenantEntity;
import com.nexus.tenant.domain.repository.TenantRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TenantService {

    private final TenantRepository tenantRepository;
    private final EntitlementService entitlementService;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public TenantService(
            TenantRepository tenantRepository,
            EntitlementService entitlementService,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.tenantRepository = tenantRepository;
        this.entitlementService = entitlementService;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<TenantDto> listAllTenants(Pageable pageable) {
        requireSuperAdmin();
        return PageResponse.from(tenantRepository.findAllByOrderByCreatedAtDesc(pageable).map(TenantDto::from));
    }

    @Transactional
    public TenantDto createTenant(String code, String name, String planCode, Set<String> enabledModules,
                                  String timezone, String currency, String customDomain) {
        requireSuperAdmin();
        if (tenantRepository.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("TENANT_CODE_EXISTS", "Tenant code already exists: " + code);
        }

        TenantEntity t = new TenantEntity();
        t.setCode(code.trim().toLowerCase());
        t.setName(name.trim());
        t.setTimezone(timezone != null && !timezone.isBlank() ? timezone : "UTC");
        t.setCurrency(currency != null && !currency.isBlank() ? currency : "USD");
        t.setCustomDomain(customDomain);
        TenantEntity saved = tenantRepository.save(t);

        entitlementService.assignOrUpdateEntitlements(
                saved.getId(),
                planCode != null && !planCode.isBlank() ? planCode : "ENTERPRISE",
                enabledModules != null ? enabledModules : Set.of("OMS", "IMS", "WMS", "PIM", "ANALYTICS")
        );

        outboxService.enqueue(
                KafkaTopics.PLATFORM_EVENTS_V1,
                "TenantCreated",
                saved.getId(),
                Map.of("tenantId", saved.getId().toString(), "code", saved.getCode(), "name", saved.getName())
        );

        auditService.record(saved.getId(), "BUSINESS", "TENANT_CREATED", "TENANT",
                saved.getId().toString(), "Created tenant " + saved.getCode());
        return TenantDto.from(saved);
    }

    @Transactional
    public TenantDto updateStatus(UUID tenantId, TenantEntity.Status status) {
        requireSuperAdmin();
        TenantEntity t = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", tenantId));
        t.setStatus(status);
        TenantEntity saved = tenantRepository.save(t);
        auditService.record(tenantId, "BUSINESS", "TENANT_STATUS_UPDATED", "TENANT",
                tenantId.toString(), "Status=" + status);
        return TenantDto.from(saved);
    }

    @Transactional(readOnly = true)
    public TenantDto getCurrentTenantSettings() {
        UUID tenantId = TenantContext.requireTenantId();
        return tenantRepository.findById(tenantId)
                .map(TenantDto::from)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", tenantId));
    }

    @Transactional
    public TenantDto updateCurrentTenantBranding(String name, String primaryColor, String customDomain, String timezone, String currency) {
        UUID tenantId = TenantContext.requireTenantId();
        TenantEntity t = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", tenantId));
        if (name != null && !name.isBlank()) t.setName(name.trim());
        if (primaryColor != null && !primaryColor.isBlank()) t.setPrimaryColor(primaryColor.trim());
        if (customDomain != null) t.setCustomDomain(customDomain.trim());
        if (timezone != null && !timezone.isBlank()) t.setTimezone(timezone.trim());
        if (currency != null && !currency.isBlank()) t.setCurrency(currency.trim());
        TenantEntity saved = tenantRepository.save(t);
        auditService.record(tenantId, "BUSINESS", "TENANT_BRANDING_UPDATED", "TENANT", tenantId.toString(), "Updated branding");
        return TenantDto.from(saved);
    }

    private void requireSuperAdmin() {
        if (!TenantContext.isSuperAdmin()) {
            throw new BusinessException("FORBIDDEN", "Platform Super Admin privileges required", HttpStatus.FORBIDDEN);
        }
    }

    public record TenantDto(
            UUID id, String code, String name, String status,
            String primaryColor, String customDomain, String timezone, String currency, Instant createdAt
    ) {
        public static TenantDto from(TenantEntity t) {
            return new TenantDto(t.getId(), t.getCode(), t.getName(), t.getStatus().name(),
                    t.getPrimaryColor(), t.getCustomDomain(), t.getTimezone(), t.getCurrency(), t.getCreatedAt());
        }
    }
}
