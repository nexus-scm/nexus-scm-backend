package com.nexus.subscription.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.subscription.application.EntitlementService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class SubscriptionController {

    private final EntitlementService entitlementService;

    public SubscriptionController(EntitlementService entitlementService) {
        this.entitlementService = entitlementService;
    }

    @GetMapping("/platform/subscriptions/plans")
    @PreAuthorize("hasAuthority('" + Permissions.PLATFORM_SUBSCRIPTION_MANAGE + "')")
    public ApiResponse<List<EntitlementService.PlanDto>> listPlans() {
        return ApiResponse.ok(entitlementService.listPlans());
    }

    @PutMapping("/platform/subscriptions/tenants/{tenantId}")
    @PreAuthorize("hasAuthority('" + Permissions.PLATFORM_SUBSCRIPTION_MANAGE + "')")
    public ApiResponse<EntitlementService.SubscriptionDto> updateTenantSubscription(
            @PathVariable UUID tenantId,
            @Valid @RequestBody UpdateSubscriptionRequest request
    ) {
        return ApiResponse.ok(entitlementService.assignOrUpdateEntitlements(tenantId, request.planCode(), request.enabledModules()));
    }

    @GetMapping("/tenants/entitlements")
    public ApiResponse<EntitlementService.SubscriptionDto> getMyEntitlements() {
        return ApiResponse.ok(entitlementService.getCurrentTenantEntitlements());
    }

    public record UpdateSubscriptionRequest(@NotBlank String planCode, @NotEmpty Set<String> enabledModules) {}
}
