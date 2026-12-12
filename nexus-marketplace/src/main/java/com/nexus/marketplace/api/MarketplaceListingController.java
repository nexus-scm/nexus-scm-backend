package com.nexus.marketplace.api;

import com.nexus.marketplace.domain.model.ListingHealthEntity;
import com.nexus.marketplace.domain.repository.ListingHealthRepository;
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
@RequestMapping("/api/v1/marketplaces/listings")
public class MarketplaceListingController {

    private final ListingHealthRepository repository;

    public MarketplaceListingController(ListingHealthRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<ListingHealthEntity>> list() {
        return ApiResponse.ok(repository.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()));
    }

    @PostMapping("/{id}/resync")
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_ALLOCATE + "')")
    @Transactional
    public ApiResponse<ListingHealthEntity> resync(@PathVariable UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        ListingHealthEntity entity = repository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ListingHealth", id));
        if ("SYNCED".equals(entity.getStatus())) {
            throw new ConflictException("LISTING_ALREADY_SYNCED", "Listing " + entity.getListingId() + " is already synced");
        }
        entity.setErrorMessage(null);
        entity.setStatus("SYNCED");
        return ApiResponse.ok(repository.save(entity));
    }
}
