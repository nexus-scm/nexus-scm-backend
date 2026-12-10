package com.nexus.integration.api;

import com.nexus.integration.domain.model.WebhookSubscriptionEntity;
import com.nexus.integration.domain.repository.WebhookSubscriptionRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/integrations/webhooks")
public class IntegrationController {

    private final WebhookSubscriptionRepository repository;

    public IntegrationController(WebhookSubscriptionRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<List<WebhookSubscriptionEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<WebhookSubscriptionEntity> register(@Valid @RequestBody RegisterWebhookRequest request) {
        WebhookSubscriptionEntity w = new WebhookSubscriptionEntity();
        w.setTenantId(TenantContext.requireTenantId());
        w.setName(request.name().trim());
        w.setEventType(request.eventType().trim().toUpperCase());
        w.setTargetUrl(request.targetUrl().trim());
        return ApiResponse.ok(repository.save(w));
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<WebhookSubscriptionEntity> retry(@PathVariable UUID id) {
        WebhookSubscriptionEntity w = repository.findByIdAndTenantId(id, TenantContext.requireTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("Webhook", id));
        w.setRetryCount(w.getRetryCount() + 1);
        w.setStatus(WebhookSubscriptionEntity.Status.ACTIVE);
        return ApiResponse.ok(repository.save(w));
    }

    public record RegisterWebhookRequest(@NotBlank String name, @NotBlank String eventType, @NotBlank String targetUrl) {}
}
