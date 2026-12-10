package com.nexus.identity.domain.repository;

import com.nexus.identity.domain.model.UserEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByEmailIgnoreCase(String email);
    Optional<UserEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    Page<UserEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    boolean existsByEmailIgnoreCase(String email);
}
