package com.nexus.tenant.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.tenant.application.TenantService;
import com.nexus.tenant.domain.model.TenantEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/platform/tenants")
public class PlatformTenantController {

    private final TenantService tenantService;

    public PlatformTenantController(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.PLATFORM_TENANT_MANAGE + "')")
    public ApiResponse<PageResponse<TenantService.TenantDto>> listTenants(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(tenantService.listAllTenants(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.PLATFORM_TENANT_MANAGE + "')")
    public ApiResponse<TenantService.TenantDto> createTenant(@Valid @RequestBody CreateTenantRequest request) {
        return ApiResponse.ok(tenantService.createTenant(
                request.code(), request.name(), request.planCode(), request.enabledModules(),
                request.timezone(), request.currency(), request.customDomain()
        ));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('" + Permissions.PLATFORM_TENANT_MANAGE + "')")
    public ApiResponse<TenantService.TenantDto> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateStatusRequest request
    ) {
        return ApiResponse.ok(tenantService.updateStatus(id, request.status()));
    }

    public record CreateTenantRequest(
            @NotBlank @Pattern(regexp = "^[a-z0-9-]+$") String code,
            @NotBlank String name,
            String planCode,
            Set<String> enabledModules,
            String timezone,
            String currency,
            String customDomain
    ) {}

    public record UpdateStatusRequest(@NotNull TenantEntity.Status status) {}
}
