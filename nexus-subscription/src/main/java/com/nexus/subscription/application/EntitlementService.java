package com.nexus.subscription.application;

import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import com.nexus.subscription.domain.model.SubscriptionPlanEntity;
import com.nexus.subscription.domain.model.TenantSubscriptionEntity;
import com.nexus.subscription.domain.repository.SubscriptionPlanRepository;
import com.nexus.subscription.domain.repository.TenantSubscriptionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class EntitlementService {

    private final TenantSubscriptionRepository subscriptionRepository;
    private final SubscriptionPlanRepository planRepository;
    private final OutboxService outboxService;

    public EntitlementService(
            TenantSubscriptionRepository subscriptionRepository,
            SubscriptionPlanRepository planRepository,
            OutboxService outboxService
    ) {
        this.subscriptionRepository = subscriptionRepository;
        this.planRepository = planRepository;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public List<PlanDto> listPlans() {
        return planRepository.findAll().stream()
                .map(p -> new PlanDto(p.getId(), p.getCode(), p.getName(), p.getMonthlyPrice(), p.getMonthlyOrderQuota()))
                .toList();
    }

    @Transactional(readOnly = true)
    public SubscriptionDto getCurrentTenantEntitlements() {
        UUID tenantId = TenantContext.requireTenantId();
        TenantSubscriptionEntity sub = subscriptionRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("TenantSubscription", tenantId));
        return SubscriptionDto.from(sub);
    }

    @Transactional(readOnly = true)
    public void requireModuleEnabled(String moduleCode) {
        UUID tenantId = TenantContext.requireTenantId();
        TenantSubscriptionEntity sub = subscriptionRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new BusinessException("SUBSCRIPTION_NOT_FOUND", "No active subscription", HttpStatus.FORBIDDEN));
        if (!"ACTIVE".equals(sub.getStatus()) || !sub.getEnabledModules().contains(moduleCode)) {
            throw new BusinessException("MODULE_NOT_ENTITLED",
                    "Module '" + moduleCode + "' is not enabled for this tenant subscription", HttpStatus.FORBIDDEN);
        }
    }

    @Transactional
    public SubscriptionDto assignOrUpdateEntitlements(UUID tenantId, String planCode, Set<String> enabledModules) {
        if (!TenantContext.isSuperAdmin()) {
            throw new BusinessException("FORBIDDEN", "Super Admin privileges required", HttpStatus.FORBIDDEN);
        }
        planRepository.findByCodeIgnoreCase(planCode)
                .orElseThrow(() -> new ResourceNotFoundException("SubscriptionPlan", planCode));

        TenantSubscriptionEntity sub = subscriptionRepository.findByTenantId(tenantId)
                .orElseGet(() -> {
                    TenantSubscriptionEntity created = new TenantSubscriptionEntity();
                    created.setTenantId(tenantId);
                    return created;
                });

        sub.setPlanCode(planCode.toUpperCase());
        if (enabledModules != null) {
            sub.setEnabledModules(enabledModules);
        }
        TenantSubscriptionEntity saved = subscriptionRepository.save(sub);

        outboxService.enqueue(
                KafkaTopics.PLATFORM_EVENTS_V1,
                "ModuleEnabled",
                saved.getId(),
                Map.of("tenantId", tenantId.toString(), "planCode", saved.getPlanCode(), "modules", saved.getEnabledModules())
        );

        return SubscriptionDto.from(saved);
    }

    public record PlanDto(UUID id, String code, String name, BigDecimal monthlyPrice, int monthlyOrderQuota) {}
    public record SubscriptionDto(UUID id, UUID tenantId, String planCode, String status, Set<String> enabledModules) {
        public static SubscriptionDto from(TenantSubscriptionEntity s) {
            return new SubscriptionDto(s.getId(), s.getTenantId(), s.getPlanCode(), s.getStatus(), s.getEnabledModules());
        }
    }
}
