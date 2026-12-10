package com.nexus.tenant.api;

import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.tenant.application.TenantService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/settings")
public class TenantSettingsController {

    private final TenantService tenantService;

    public TenantSettingsController(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    @GetMapping
    public ApiResponse<TenantService.TenantDto> getSettings() {
        return ApiResponse.ok(tenantService.getCurrentTenantSettings());
    }

    @PutMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<TenantService.TenantDto> updateSettings(@RequestBody UpdateBrandingRequest request) {
        return ApiResponse.ok(tenantService.updateCurrentTenantBranding(
                request.name(), request.primaryColor(), request.customDomain(), request.timezone(), request.currency()
        ));
    }

    public record UpdateBrandingRequest(String name, String primaryColor, String customDomain, String timezone, String currency) {}
}
