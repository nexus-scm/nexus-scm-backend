package com.nexus.scm.security;

import com.nexus.scm.core.JsonUtils;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

@Service
public class AuditService {
    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(
            String tenantId,
            String actorEmail,
            String actorRole,
            String impersonatedBy,
            String action,
            String target,
            String severity,
            Object beforeState,
            Object afterState,
            Map<String, Object> metadata
    ) {
        jdbc.update(
                "INSERT INTO audit_logs (id, tenant_id, actor_email, actor_role, impersonated_by, action, target, severity, before_state, after_state, request_id, metadata) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?::jsonb)",
                UUID.randomUUID().toString(),
                tenantId,
                actorEmail,
                actorRole,
                impersonatedBy,
                action,
                target,
                severity == null ? "INFO" : severity,
                beforeState == null ? null : JsonUtils.toJson(beforeState),
                afterState == null ? null : JsonUtils.toJson(afterState),
                MDC.get("requestId"),
                JsonUtils.toJson(metadata == null ? Map.of() : metadata)
        );
    }

    public void record(AuthContext ctx, String action, String target, String severity, Map<String, Object> metadata) {
        record(
                ctx.tenantId(),
                ctx.email(),
                ctx.role(),
                ctx.impersonatedBy(),
                action,
                target,
                severity,
                null,
                null,
                metadata
        );
    }
}
