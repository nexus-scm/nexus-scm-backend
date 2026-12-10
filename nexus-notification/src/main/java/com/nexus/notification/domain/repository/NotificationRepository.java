package com.nexus.notification.domain.repository;

import com.nexus.notification.domain.model.NotificationEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface NotificationRepository extends JpaRepository<NotificationEntity, UUID> {
    Page<NotificationEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
}
