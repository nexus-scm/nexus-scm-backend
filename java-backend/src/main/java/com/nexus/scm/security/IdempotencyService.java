package com.nexus.scm.security;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.JsonUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class IdempotencyService {
    private final JdbcTemplate jdbc;

    public IdempotencyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ResponseEntity<Object>> lookup(String tenantId, String key, String method, String path) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT method, path, status_code, response_body FROM idempotency_keys " +
                        "WHERE tenant_id = ? AND idempotency_key = ? AND created_at > NOW() - INTERVAL '24 hours'",
                tenantId, key.trim()
        );
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> row = rows.get(0);
        if (!method.equalsIgnoreCase(String.valueOf(row.get("method")))
                || !path.equals(String.valueOf(row.get("path")))) {
            throw new ApiException(
                    "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency-Key was already used for a different endpoint or HTTP method",
                    HttpStatus.CONFLICT
            );
        }
        int statusCode = row.get("status_code") instanceof Number n ? n.intValue() : 200;
        Object body = JsonUtils.readMap(row.get("response_body"));
        return Optional.of(ResponseEntity.status(statusCode)
                .header("X-Idempotent-Replay", "true")
                .body(body));
    }

    public void store(String tenantId, String key, String method, String path, int statusCode, Object responseBody) {
        if (key == null || key.isBlank()) {
            return;
        }
        jdbc.update(
                "INSERT INTO idempotency_keys (id, tenant_id, idempotency_key, method, path, status_code, response_body) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb) " +
                        "ON CONFLICT (tenant_id, idempotency_key) DO NOTHING",
                UUID.randomUUID().toString(),
                tenantId,
                key.trim(),
                method.toUpperCase(),
                path,
                statusCode,
                JsonUtils.toJson(responseBody)
        );
    }
}
