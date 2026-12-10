package com.nexus.integration.domain.repository;

import com.nexus.integration.domain.model.WebhookSubscriptionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookSubscriptionRepository extends JpaRepository<WebhookSubscriptionEntity, UUID> {
    List<WebhookSubscriptionEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<WebhookSubscriptionEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
