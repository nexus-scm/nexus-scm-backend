package com.nexus.identity.infrastructure;

import com.nexus.shared.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenProvider tokenProvider;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            String corrHeader = request.getHeader("X-Correlation-Id");
            UUID correlationId = corrHeader != null ? parseSafeUuid(corrHeader) : UUID.randomUUID();

            if (header != null && header.startsWith("Bearer ")) {
                String token = header.substring(7);
                Claims claims = tokenProvider.parseToken(token);
                UUID userId = UUID.fromString(claims.getSubject());
                UUID tenantId = tokenProvider.extractUuid(claims, "tid");
                String email = claims.get("email", String.class);
                boolean superAdmin = Boolean.TRUE.equals(claims.get("superAdmin", Boolean.class));

                List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                for (String role : tokenProvider.extractStringList(claims, "roles")) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
                }
                for (String perm : tokenProvider.extractStringList(claims, "perms")) {
                    authorities.add(new SimpleGrantedAuthority(perm));
                }

                TenantContext.set(tenantId, userId, email, superAdmin, correlationId);
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(email, null, authorities));
            }
        } catch (JwtException | IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private UUID parseSafeUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return UUID.randomUUID();
        }
    }
}
