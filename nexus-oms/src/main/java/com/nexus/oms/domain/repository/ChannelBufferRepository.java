package com.nexus.oms.domain.repository;

import com.nexus.oms.domain.model.ChannelBufferEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChannelBufferRepository extends JpaRepository<ChannelBufferEntity, UUID> {
    List<ChannelBufferEntity> findByTenantIdOrderByChannelNameAsc(UUID tenantId);
    Optional<ChannelBufferEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
