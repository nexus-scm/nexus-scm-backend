package com.nexus.identity.application;

import com.nexus.audit.application.AuditService;
import com.nexus.identity.domain.model.RefreshTokenEntity;
import com.nexus.identity.domain.model.UserEntity;
import com.nexus.identity.domain.repository.RefreshTokenRepository;
import com.nexus.identity.domain.repository.UserRepository;
import com.nexus.identity.infrastructure.JwtProperties;
import com.nexus.identity.infrastructure.JwtTokenProvider;
import com.nexus.shared.exception.BusinessException;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final JwtProperties jwtProperties;
    private final AuditService auditService;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            JwtProperties jwtProperties,
            AuditService auditService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.jwtProperties = jwtProperties;
        this.auditService = auditService;
    }

    @Transactional
    public AuthResponse login(String email, String rawPassword) {
        UserEntity user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> {
                    auditService.record(null, "SECURITY", "LOGIN_FAILED", "USER", email, "Unknown email");
                    return new BusinessException("INVALID_CREDENTIALS", "Invalid email or password", HttpStatus.UNAUTHORIZED);
                });

        if (user.getStatus() == UserEntity.Status.SUSPENDED) {
            throw new BusinessException("ACCOUNT_SUSPENDED", "Account is suspended", HttpStatus.FORBIDDEN);
        }

        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now())) {
            throw new BusinessException("ACCOUNT_LOCKED", "Account temporarily locked", HttpStatus.LOCKED);
        }

        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= jwtProperties.getMaxFailedAttempts()) {
                user.setLockedUntil(Instant.now().plus(jwtProperties.getLockoutMinutes(), ChronoUnit.MINUTES));
                auditService.record(user.getTenantId(), "SECURITY", "ACCOUNT_LOCKED", "USER",
                        user.getId().toString(), "Locked after " + attempts + " failed attempts");
            } else {
                auditService.record(user.getTenantId(), "SECURITY", "LOGIN_FAILED", "USER",
                        user.getId().toString(), "Bad password attempt " + attempts);
            }
            userRepository.save(user);
            throw new BusinessException("INVALID_CREDENTIALS", "Invalid email or password", HttpStatus.UNAUTHORIZED);
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        String accessToken = jwtTokenProvider.createAccessToken(user);
        String rawRefreshToken = issueRefreshToken(user, UUID.randomUUID());
        auditService.record(user.getTenantId(), "SECURITY", "LOGIN_SUCCESS", "USER", user.getId().toString(), "Logged in");

        return new AuthResponse(accessToken, rawRefreshToken, toUserProfile(user));
    }

    @Transactional
    public AuthResponse refresh(String rawRefreshToken) {
        String hash = sha256(rawRefreshToken);
        RefreshTokenEntity existing = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new BusinessException("INVALID_REFRESH_TOKEN", "Refresh token invalid", HttpStatus.UNAUTHORIZED));

        if (existing.isRevoked()) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId());
            auditService.record(existing.getTenantId(), "SECURITY", "REFRESH_TOKEN_REUSE",
                    "REFRESH_TOKEN", existing.getFamilyId().toString(), "Revoked token family");
            throw new BusinessException("TOKEN_REVOKED", "Refresh token revoked", HttpStatus.UNAUTHORIZED);
        }

        if (existing.getExpiresAt().isBefore(Instant.now())) {
            throw new BusinessException("TOKEN_EXPIRED", "Refresh token expired", HttpStatus.UNAUTHORIZED);
        }

        UserEntity user = userRepository.findById(existing.getUserId())
                .orElseThrow(() -> new BusinessException("USER_NOT_FOUND", "User not found", HttpStatus.UNAUTHORIZED));

        String newRaw = generateOpaqueToken();
        String newHash = sha256(newRaw);
        existing.setRevoked(true);
        existing.setReplacedByHash(newHash);
        refreshTokenRepository.save(existing);

        RefreshTokenEntity next = new RefreshTokenEntity();
        next.setUserId(user.getId());
        next.setTenantId(user.getTenantId());
        next.setTokenHash(newHash);
        next.setFamilyId(existing.getFamilyId());
        next.setExpiresAt(Instant.now().plus(jwtProperties.getJwt().getRefreshTokenDays(), ChronoUnit.DAYS));
        refreshTokenRepository.save(next);

        return new AuthResponse(jwtTokenProvider.createAccessToken(user), newRaw, toUserProfile(user));
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            refreshTokenRepository.findByTokenHash(sha256(rawRefreshToken))
                    .ifPresent(t -> refreshTokenRepository.revokeFamily(t.getFamilyId()));
        }
        UUID userId = TenantContext.getUserId();
        if (userId != null) {
            auditService.record(TenantContext.getTenantId(), "SECURITY", "LOGOUT", "USER", userId.toString(), "Logged out");
        }
    }

    @Transactional(readOnly = true)
    public UserProfile getCurrentUser() {
        UUID userId = TenantContext.getUserId();
        if (userId == null) {
            throw new BusinessException("UNAUTHORIZED", "Not authenticated", HttpStatus.UNAUTHORIZED);
        }
        return userRepository.findById(userId)
                .map(AuthService::toUserProfile)
                .orElseThrow(() -> new BusinessException("USER_NOT_FOUND", "User not found", HttpStatus.UNAUTHORIZED));
    }

    private String issueRefreshToken(UserEntity user, UUID familyId) {
        String raw = generateOpaqueToken();
        RefreshTokenEntity entity = new RefreshTokenEntity();
        entity.setUserId(user.getId());
        entity.setTenantId(user.getTenantId());
        entity.setTokenHash(sha256(raw));
        entity.setFamilyId(familyId);
        entity.setExpiresAt(Instant.now().plus(jwtProperties.getJwt().getRefreshTokenDays(), ChronoUnit.DAYS));
        refreshTokenRepository.save(entity);
        return raw;
    }

    private String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static UserProfile toUserProfile(UserEntity user) {
        Set<String> roles = user.getRoles().stream().map(r -> r.getName()).collect(Collectors.toSet());
        Set<String> permissions = user.getRoles().stream().flatMap(r -> r.getPermissions().stream()).collect(Collectors.toSet());
        return new UserProfile(user.getId(), user.getTenantId(), user.getEmail(), user.getFullName(),
                user.isSuperAdmin(), user.getStatus().name(), roles, permissions);
    }

    public record AuthResponse(String accessToken, String refreshToken, UserProfile user) {}
    public record UserProfile(UUID id, UUID tenantId, String email, String fullName, boolean superAdmin,
                              String status, Set<String> roles, Set<String> permissions) {}
}
