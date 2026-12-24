package com.nexus.scm.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestContextFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestContextFilter.class);
    private static final int RATE_LIMIT_GENERAL = 240;
    private static final int RATE_LIMIT_AUTH = 20;
    private static final long WINDOW_MS = 60_000L;

    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String incomingId = request.getHeader("X-Request-Id");
        String requestId = (incomingId != null && !incomingId.isBlank())
                ? incomingId.replaceAll("[^a-zA-Z0-9._-]", "")
                : UUID.randomUUID().toString();
        if (requestId.isBlank()) requestId = UUID.randomUUID().toString();

        MDC.put("requestId", requestId);
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");

        long start = System.currentTimeMillis();
        String path = request.getRequestURI();

        try {
            if (!"OPTIONS".equalsIgnoreCase(request.getMethod()) && !path.startsWith("/health") && !path.startsWith("/actuator")) {
                boolean isAuth = path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/forgot-password");
                String key = (isAuth ? "auth:" : "api:") + clientIp(request);
                int max = isAuth ? RATE_LIMIT_AUTH : RATE_LIMIT_GENERAL;
                if (!allowRequest(key, max)) {
                    response.setStatus(429);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write(JsonUtils.toJson(ApiResponse.error(
                            "RATE_LIMIT_EXCEEDED",
                            "Too many requests. Please retry shortly.",
                            List.of(),
                            null,
                            requestId
                    )));
                    return;
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            long duration = System.currentTimeMillis() - start;
            if (!path.startsWith("/actuator")) {
                log.info("{\"requestId\":\"{}\",\"method\":\"{}\",\"path\":\"{}\",\"status\":{},\"durationMs\":{}}",
                        requestId, request.getMethod(), path, response.getStatus(), duration);
            }
            MDC.clear();
        }
    }

    private boolean allowRequest(String key, int maxPerWindow) {
        long now = System.currentTimeMillis();
        Deque<Long> deque = buckets.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && now - deque.peekFirst() > WINDOW_MS) {
                deque.pollFirst();
            }
            if (deque.size() >= maxPerWindow) {
                return false;
            }
            deque.addLast(now);
            return true;
        }
    }

    private String clientIp(HttpServletRequest req) {
        String forwarded = req.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr() == null ? "unknown" : req.getRemoteAddr();
    }
}
