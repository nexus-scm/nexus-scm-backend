package com.nexus.omnichannel.api;

import com.nexus.omnichannel.domain.model.StoreFulfillmentTaskEntity;
import com.nexus.omnichannel.domain.repository.StoreFulfillmentTaskRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/omnichannel/store-tasks")
public class OmnichannelController {

    private final StoreFulfillmentTaskRepository repository;

    public OmnichannelController(StoreFulfillmentTaskRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<PageResponse<StoreFulfillmentTaskEntity>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(PageResponse.from(repository.findByTenantIdOrderByCreatedAtDesc(
                TenantContext.requireTenantId(), PageRequest.of(page, Math.min(size, 100)))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_CREATE + "')")
    public ApiResponse<StoreFulfillmentTaskEntity> create(@Valid @RequestBody CreateStoreTaskRequest request) {
        StoreFulfillmentTaskEntity t = new StoreFulfillmentTaskEntity();
        t.setTenantId(TenantContext.requireTenantId());
        t.setTicketNumber(request.fulfillmentMode().toUpperCase() + "-" + System.currentTimeMillis());
        t.setOrderId(request.orderId());
        t.setStoreFacilityId(request.storeFacilityId());
        t.setFulfillmentMode(request.fulfillmentMode().toUpperCase());
        return ApiResponse.ok(repository.save(t));
    }

    public record CreateStoreTaskRequest(@NotNull UUID orderId, @NotNull UUID storeFacilityId, @NotBlank String fulfillmentMode) {}
}
