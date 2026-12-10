package com.nexus.identity.application;

import com.nexus.audit.application.AuditService;
import com.nexus.identity.domain.model.RoleEntity;
import com.nexus.identity.domain.model.UserEntity;
import com.nexus.identity.domain.repository.RoleRepository;
import com.nexus.identity.domain.repository.UserRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class UserManagementService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final OutboxService outboxService;
    private final AuditService auditService;

    public UserManagementService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            OutboxService outboxService,
            AuditService auditService
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.outboxService = outboxService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<AuthService.UserProfile> listUsers(Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        return PageResponse.from(userRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable).map(AuthService::toUserProfile));
    }

    @Transactional
    public AuthService.UserProfile createUser(String email, String fullName, String password, Set<String> roleNames) {
        UUID tenantId = TenantContext.requireTenantId();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("EMAIL_EXISTS", "A user with this email already exists");
        }

        UserEntity user = new UserEntity();
        user.setTenantId(tenantId);
        user.setEmail(email.trim().toLowerCase());
        user.setFullName(fullName.trim());
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setSuperAdmin(false);
        user.setRoles(resolveRoles(roleNames, tenantId));

        UserEntity saved = userRepository.save(user);
        outboxService.enqueue(KafkaTopics.PLATFORM_EVENTS_V1, "UserInvited", saved.getId(),
                Map.of("userId", saved.getId().toString(), "email", saved.getEmail(), "tenantId", tenantId.toString()));
        auditService.record(tenantId, "SECURITY", "USER_CREATED", "USER", saved.getId().toString(), saved.getEmail());
        return AuthService.toUserProfile(saved);
    }

    @Transactional
    public AuthService.UserProfile updateRoles(UUID userId, Set<String> roleNames) {
        UUID tenantId = TenantContext.requireTenantId();
        UserEntity user = userRepository.findByIdAndTenantId(userId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        user.setRoles(resolveRoles(roleNames, tenantId));
        UserEntity saved = userRepository.save(user);
        auditService.record(tenantId, "SECURITY", "USER_ROLES_UPDATED", "USER", userId.toString(), roleNames.toString());
        return AuthService.toUserProfile(saved);
    }

    @Transactional(readOnly = true)
    public List<RoleDto> listRoles() {
        UUID tenantId = TenantContext.requireTenantId();
        return roleRepository.findByTenantIdOrTenantIdIsNullOrderByNameAsc(tenantId).stream()
                .filter(r -> !"PLATFORM_SUPER_ADMIN".equals(r.getName()))
                .map(r -> new RoleDto(r.getId(), r.getName(), r.getDescription(), r.isSystemRole(), r.getPermissions()))
                .toList();
    }

    private Set<RoleEntity> resolveRoles(Set<String> roleNames, UUID tenantId) {
        Set<RoleEntity> result = new HashSet<>();
        List<RoleEntity> available = roleRepository.findByTenantIdOrTenantIdIsNullOrderByNameAsc(tenantId);
        for (String name : roleNames) {
            if ("PLATFORM_SUPER_ADMIN".equalsIgnoreCase(name)) continue;
            available.stream().filter(r -> r.getName().equalsIgnoreCase(name)).findFirst().ifPresent(result::add);
        }
        if (result.isEmpty()) {
            available.stream().filter(r -> "READ_ONLY_ANALYST".equals(r.getName())).findFirst().ifPresent(result::add);
        }
        return result;
    }

    public record RoleDto(UUID id, String name, String description, boolean systemRole, Set<String> permissions) {}
}
