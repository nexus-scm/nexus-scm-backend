package com.nexus.identity.domain.repository;

import com.nexus.identity.domain.model.RoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoleRepository extends JpaRepository<RoleEntity, UUID> {
    Optional<RoleEntity> findByNameAndTenantIdIsNull(String name);
    List<RoleEntity> findByTenantIdOrTenantIdIsNullOrderByNameAsc(UUID tenantId);
}
