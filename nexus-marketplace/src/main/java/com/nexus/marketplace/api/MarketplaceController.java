package com.nexus.marketplace.api;

import com.nexus.marketplace.domain.model.MarketplaceConnectorEntity;
import com.nexus.marketplace.domain.repository.MarketplaceConnectorRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/marketplaces/connectors")
public class MarketplaceController {

    private final MarketplaceConnectorRepository repository;

    public MarketplaceController(MarketplaceConnectorRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<List<MarketplaceConnectorEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByStoreNameAsc(TenantContext.requireTenantId()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_SETTINGS_MANAGE + "')")
    public ApiResponse<MarketplaceConnectorEntity> create(@Valid @RequestBody CreateConnectorRequest request) {
        MarketplaceConnectorEntity c = new MarketplaceConnectorEntity();
        c.setTenantId(TenantContext.requireTenantId());
        c.setChannelCode(request.channelCode().trim().toUpperCase());
        c.setStoreName(request.storeName().trim());
        return ApiResponse.ok(repository.save(c));
    }

    public record CreateConnectorRequest(@NotBlank String channelCode, @NotBlank String storeName) {}
}
