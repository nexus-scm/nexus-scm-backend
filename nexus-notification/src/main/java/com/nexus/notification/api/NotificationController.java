package com.nexus.notification.api;

import com.nexus.notification.domain.model.NotificationEntity;
import com.nexus.notification.domain.repository.NotificationRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationRepository repository;

    public NotificationController(NotificationRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public ApiResponse<PageResponse<NotificationEntity>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(PageResponse.from(repository.findByTenantIdOrderByCreatedAtDesc(
                TenantContext.requireTenantId(), PageRequest.of(page, Math.min(size, 100)))));
    }
}
