package com.nexus.audit.application;

import com.nexus.audit.domain.model.AuditEventEntity;
import com.nexus.audit.domain.repository.AuditEventRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID tenantId, String category, String action, String resourceType, String resourceId, String details) {
        AuditEventEntity event = new AuditEventEntity();
        event.setTenantId(tenantId != null ? tenantId : TenantContext.getTenantId());
        event.setActorId(TenantContext.getUserId());
        event.setActorUsername(TenantContext.getUsername());
        event.setCategory(category);
        event.setAction(action);
        event.setResourceType(resourceType);
        event.setResourceId(resourceId);
        event.setCorrelationId(TenantContext.getCorrelationId());
        event.setDetails(details);
        repository.save(event);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEventDto> listForCurrentTenant(String category, Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        Page<AuditEventEntity> page = (category != null && !category.isBlank())
                ? repository.findByTenantIdAndCategoryOrderByCreatedAtDesc(tenantId, category, pageable)
                : repository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable);
        return PageResponse.from(page.map(AuditEventDto::from));
    }

    public record AuditEventDto(
            UUID id, UUID tenantId, UUID actorId, String actorUsername,
            String category, String action, String resourceType, String resourceId,
            UUID correlationId, String details, Instant createdAt
    ) {
        public static AuditEventDto from(AuditEventEntity e) {
            return new AuditEventDto(e.getId(), e.getTenantId(), e.getActorId(), e.getActorUsername(),
                    e.getCategory(), e.getAction(), e.getResourceType(), e.getResourceId(),
                    e.getCorrelationId(), e.getDetails(), e.getCreatedAt());
        }
    }
}
