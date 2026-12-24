package com.nexus.scm.core;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Map;

@RestController
public class HealthController {
    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/")
    public ResponseEntity<Void> root() {
        return ResponseEntity.status(302).location(URI.create("/swagger-ui/index.html")).build();
    }

    @GetMapping("/health/live")
    public ApiResponse<Map<String, Object>> live() {
        return ApiResponse.ok(Map.of("status", "UP", "service", "nexus-scm-java-backend"));
    }

    @GetMapping("/health/ready")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ready() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return ResponseEntity.ok(ApiResponse.ok(Map.of("status", "READY", "database", "UP")));
        } catch (Exception e) {
            return ResponseEntity.status(503).body(ApiResponse.ok(Map.of("status", "DEGRADED", "database", "DOWN")));
        }
    }
}
