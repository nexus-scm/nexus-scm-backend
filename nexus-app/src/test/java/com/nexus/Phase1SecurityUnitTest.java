package com.nexus;

import com.nexus.identity.application.AuthService;
import com.nexus.identity.domain.model.RoleEntity;
import com.nexus.identity.domain.model.UserEntity;
import com.nexus.identity.infrastructure.JwtProperties;
import com.nexus.identity.infrastructure.JwtTokenProvider;
import com.nexus.shared.security.Permissions;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class Phase1SecurityUnitTest {

    @Test
    void jwtEmbedsTenantRolesAndGranularPermissions() {
        JwtProperties props = new JwtProperties();
        props.getJwt().setSecret("phase1-unit-test-jwt-signing-secret-at-least-32-bytes");
        JwtTokenProvider provider = new JwtTokenProvider(props);
        provider.init();

        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        RoleEntity role = new RoleEntity();
        role.setName("OPERATIONS_MANAGER");
        role.setPermissions(Set.of(Permissions.OMS_ORDER_ALLOCATE, Permissions.INVENTORY_STOCK_VIEW));

        UserEntity user = new UserEntity();
        user.setId(userId);
        user.setTenantId(tenantId);
        user.setEmail("ops@globalretail.io");
        user.setFullName("Ops Manager");
        user.setRoles(Set.of(role));

        String token = provider.createAccessToken(user);
        Claims claims = provider.parseToken(token);

        assertEquals(userId.toString(), claims.getSubject());
        assertEquals(tenantId, provider.extractUuid(claims, "tid"));
        assertTrue(provider.extractStringList(claims, "perms").contains(Permissions.OMS_ORDER_ALLOCATE));
    }

    @Test
    void sha256NeverReturnsPlaintextRefreshToken() {
        String raw = "opaque-refresh-token-value";
        String hash = AuthService.sha256(raw);
        assertNotEquals(raw, hash);
        assertEquals(64, hash.length());
        assertEquals(hash, AuthService.sha256(raw));
    }
}
