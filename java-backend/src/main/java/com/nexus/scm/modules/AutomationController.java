package com.nexus.scm.modules;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.JwtService;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class AutomationController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;

    public AutomationController(JdbcTemplate jdbc, SecurityGuard guard, EventBusService events) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
    }

    // ============ WORKFLOWS & KAHN DAG CYCLE DETECTION ============

    @GetMapping("/workflows/rules")
    public ApiResponse<List<Map<String, Object>>> listRules() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WORKFLOWS);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, name, trigger_topic AS \"triggerTopic\", condition_expr AS \"conditionExpr\", " +
                        "action_type AS \"actionType\", action_config AS \"actionConfig\", enabled, executions, version, published_at AS \"publishedAt\" " +
                        "FROM workflow_rules WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/workflows/rules")
    @Transactional
    public ApiResponse<Map<String, Object>> createRule(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WORKFLOWS, SecurityConstants.PERM_WORKFLOW_MANAGE);
        String id = "wf-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update(
                "INSERT INTO workflow_rules (id, tenant_id, name, trigger_topic, condition_expr, action_type, action_config, enabled, executions, version) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, TRUE, 0, 1)",
                id, ctx.tenantId(), JsonUtils.str(body, "name", "Automation Rule"),
                JsonUtils.str(body, "triggerTopic", SecurityConstants.TOPIC_OMS_ORDERS),
                JsonUtils.str(body, "conditionExpr", "true"),
                JsonUtils.str(body, "actionType", "NOTIFY"),
                JsonUtils.toJson(body.getOrDefault("actionConfig", Map.of()))
        );
        return ApiResponse.ok(Map.of("id", id, "enabled", true));
    }

    @GetMapping("/workflows/graph")
    public ApiResponse<Map<String, Object>> getGraph() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_WORKFLOWS);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, nodes, edges, version, published, updated_at AS \"updatedAt\" FROM workflow_graphs WHERE tenant_id = ?",
                ctx.tenantId()
        );
        if (rows.isEmpty()) {
            return ApiResponse.ok(Map.of("nodes", List.of(), "edges", List.of(), "version", 1, "published", false));
        }
        Map<String, Object> row = rows.get(0);
        return ApiResponse.ok(Map.of(
                "id", row.get("id"),
                "nodes", JsonUtils.readMapList(row.get("nodes")),
                "edges", JsonUtils.readMapList(row.get("edges")),
                "version", row.get("version"),
                "published", Boolean.TRUE.equals(row.get("published"))
        ));
    }

    @PutMapping("/workflows/graph")
    @Transactional
    public ApiResponse<Map<String, Object>> saveGraph(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_WORKFLOWS, SecurityConstants.PERM_WORKFLOW_MANAGE);
        List<Map<String, Object>> nodes = JsonUtils.readMapList(body.get("nodes"));
        List<Map<String, Object>> edges = JsonUtils.readMapList(body.get("edges"));
        validateDag(nodes, edges);
        boolean published = JsonUtils.boolVal(body, "published", false);

        jdbc.update(
                "INSERT INTO workflow_graphs (id, tenant_id, nodes, edges, version, published, updated_at) " +
                        "VALUES (?, ?, ?::jsonb, ?::jsonb, 1, ?, NOW()) " +
                        "ON CONFLICT (tenant_id) DO UPDATE SET nodes = EXCLUDED.nodes, edges = EXCLUDED.edges, " +
                        "version = workflow_graphs.version + 1, published = EXCLUDED.published, updated_at = NOW()",
                UUID.randomUUID().toString(), ctx.tenantId(), JsonUtils.toJson(nodes), JsonUtils.toJson(edges), published
        );
        return ApiResponse.ok(Map.of("saved", true, "nodeCount", nodes.size(), "edgeCount", edges.size(), "published", published));
    }

    /**
     * Kahn's algorithm cycle detection for workflow DAGs. Throws 422 WORKFLOW_CYCLE_DETECTED if cyclic.
     */
    public static void validateDag(List<Map<String, Object>> nodes, List<Map<String, Object>> edges) {
        Set<String> nodeIds = new LinkedHashSet<>();
        for (Map<String, Object> n : nodes) {
            String id = JsonUtils.str(n, "id", "");
            if (!id.isBlank()) nodeIds.add(id);
        }
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adj = new HashMap<>();
        for (String id : nodeIds) {
            inDegree.put(id, 0);
            adj.put(id, new ArrayList<>());
        }
        for (Map<String, Object> e : edges) {
            String src = JsonUtils.str(e, "source", JsonUtils.str(e, "from", ""));
            String dst = JsonUtils.str(e, "target", JsonUtils.str(e, "to", ""));
            if (src.isBlank() || dst.isBlank()) continue;
            if (src.equals(dst)) {
                throw new ApiException("WORKFLOW_CYCLE_DETECTED", "Self-loop detected on node " + src, HttpStatus.UNPROCESSABLE_ENTITY);
            }
            nodeIds.add(src);
            nodeIds.add(dst);
            inDegree.putIfAbsent(src, 0);
            inDegree.put(dst, inDegree.getOrDefault(dst, 0) + 1);
            adj.computeIfAbsent(src, k -> new ArrayList<>()).add(dst);
        }
        Deque<String> queue = new ArrayDeque<>();
        for (String id : nodeIds) {
            if (inDegree.getOrDefault(id, 0) == 0) queue.add(id);
        }
        int visited = 0;
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            visited++;
            for (String nxt : adj.getOrDefault(cur, List.of())) {
                int deg = inDegree.getOrDefault(nxt, 0) - 1;
                inDegree.put(nxt, deg);
                if (deg == 0) queue.add(nxt);
            }
        }
        if (visited < nodeIds.size()) {
            throw new ApiException("WORKFLOW_CYCLE_DETECTED", "Workflow graph contains a cycle and cannot be saved", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    // ============ COPILOT INSIGHTS (RULE-BASED OVER LIVE DB) ============

    @GetMapping("/copilot/insights")
    public ApiResponse<List<Map<String, Object>>> insights() {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_AI_COPILOT);
        Integer exceptions = jdbc.queryForObject("SELECT COUNT(*) FROM sales_orders WHERE tenant_id = ? AND status = 'EXCEPTION'", Integer.class, ctx.tenantId());
        Integer lowStock = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_balances WHERE tenant_id = ? AND available <= reorder_point", Integer.class, ctx.tenantId());
        Integer ndrs = jdbc.queryForObject("SELECT COUNT(*) FROM shipments WHERE tenant_id = ? AND status = 'NDR'", Integer.class, ctx.tenantId());

        return ApiResponse.ok(List.of(
                Map.of("category", "DOM_ALLOCATION", "severity", (exceptions != null && exceptions > 0) ? "HIGH" : "INFO",
                        "message", (exceptions == null ? 0 : exceptions) + " order(s) currently in EXCEPTION due to ATP shortages."),
                Map.of("category", "REPLENISHMENT", "severity", (lowStock != null && lowStock > 0) ? "MEDIUM" : "INFO",
                        "message", (lowStock == null ? 0 : lowStock) + " SKU(s) are at or below reorder point."),
                Map.of("category", "LAST_MILE", "severity", (ndrs != null && ndrs > 0) ? "HIGH" : "INFO",
                        "message", (ndrs == null ? 0 : ndrs) + " shipment(s) flagged as NDR pending reattempt or RTO conversion.")
        ));
    }

    // ============ INTEGRATIONS: WEBHOOKS, API KEYS & KAFKA EVENTS ============

    @GetMapping("/integrations/webhooks")
    public ApiResponse<List<Map<String, Object>>> listWebhooks() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, name, url, events, status, latency_ms AS \"latencyMs\", last_status_code AS \"lastStatusCode\", " +
                        "failure_count AS \"failureCount\", last_delivered_at AS \"lastDeliveredAt\" " +
                        "FROM webhooks WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/integrations/webhooks")
    @Transactional
    public ApiResponse<Map<String, Object>> createWebhook(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        String url = JsonUtils.str(body, "url", "");
        if (!EventBusService.isSafeWebhookUrl(url)) {
            throw new ApiException(
                    "WEBHOOK_SSRF_BLOCKED",
                    "Webhook URL must be a public HTTP(S) address (private, loopback, and metadata IPs are blocked)",
                    HttpStatus.UNPROCESSABLE_ENTITY
            );
        }
        String id = "whk-" + UUID.randomUUID().toString().substring(0, 8);
        String secret = "whsec_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update(
                "INSERT INTO webhooks (id, tenant_id, name, url, events, secret, status) VALUES (?, ?, ?, ?, ?::jsonb, ?, 'ACTIVE')",
                id, ctx.tenantId(), JsonUtils.str(body, "name", "ERP Webhook"), url,
                JsonUtils.toJson(body.getOrDefault("events", List.of("*"))), secret
        );
        return ApiResponse.ok(Map.of("id", id, "url", url, "secret", secret, "status", "ACTIVE"));
    }

    @GetMapping("/integrations/api-keys")
    public ApiResponse<List<Map<String, Object>>> listApiKeys() {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, name, key_prefix AS \"keyPrefix\", scopes, last_used_at AS \"lastUsedAt\", revoked, created_at AS \"createdAt\" " +
                        "FROM api_keys WHERE tenant_id = ? ORDER BY created_at DESC",
                ctx.tenantId()
        ));
    }

    @PostMapping("/integrations/api-keys")
    @Transactional
    public ApiResponse<Map<String, Object>> createApiKey(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        String id = "key-" + UUID.randomUUID().toString().substring(0, 8);
        String rawKey = "nxs_live_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = rawKey.substring(0, 16);
        jdbc.update(
                "INSERT INTO api_keys (id, tenant_id, name, key_prefix, key_hash, scopes, revoked) VALUES (?, ?, ?, ?, ?, ?::jsonb, FALSE)",
                id, ctx.tenantId(), JsonUtils.str(body, "name", "Integration Key"),
                prefix, JwtService.sha256Hex(rawKey), JsonUtils.toJson(body.getOrDefault("scopes", SecurityConstants.ALL_PERMISSIONS))
        );
        return ApiResponse.ok(Map.of("id", id, "keyPrefix", prefix, "apiKey", rawKey));
    }

    @DeleteMapping("/integrations/api-keys/{id}")
    @Transactional
    public ApiResponse<Map<String, Object>> revokeApiKey(@PathVariable String id) {
        AuthContext ctx = guard.requirePermission(SecurityConstants.PERM_SETTINGS_MANAGE);
        jdbc.update("UPDATE api_keys SET revoked = TRUE WHERE tenant_id = ? AND id = ?", ctx.tenantId(), id);
        return ApiResponse.ok(Map.of("id", id, "revoked", true));
    }

    @GetMapping("/events")
    public ApiResponse<List<Map<String, Object>>> listEvents(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit
    ) {
        AuthContext ctx = guard.requireActiveTenant();
        int cap = Math.min(Math.max(limit, 1), 200);
        if (status != null && !status.isBlank()) {
            return ApiResponse.ok(jdbc.queryForList(
                    "SELECT id, event_id AS \"eventId\", topic, partition_key AS \"partitionKey\", event_type AS \"eventType\", " +
                            "source_module AS \"sourceModule\", summary, payload, status, attempts, last_error AS \"lastError\", created_at AS \"createdAt\" " +
                            "FROM domain_events WHERE tenant_id = ? AND status = ? ORDER BY created_at DESC LIMIT ?",
                    ctx.tenantId(), status.toUpperCase(), cap
            ));
        }
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, event_id AS \"eventId\", topic, partition_key AS \"partitionKey\", event_type AS \"eventType\", " +
                        "source_module AS \"sourceModule\", summary, payload, status, attempts, last_error AS \"lastError\", created_at AS \"createdAt\" " +
                        "FROM domain_events WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                ctx.tenantId(), cap
        ));
    }

    @PostMapping("/events/{id}/replay")
    @Transactional
    public ApiResponse<Map<String, Object>> replayEvent(@PathVariable String id) {
        AuthContext ctx = guard.requireActiveTenant();
        int updated = jdbc.update(
                "UPDATE domain_events SET status = 'PENDING', attempts = 0, last_error = NULL WHERE tenant_id = ? AND (id = ? OR event_id = ?)",
                ctx.tenantId(), id, id
        );
        if (updated == 0) throw new ApiException("NOT_FOUND", "Domain event not found", HttpStatus.NOT_FOUND);
        return ApiResponse.ok(Map.of("id", id, "status", "PENDING"));
    }

    @GetMapping(value = "/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        AuthContext ctx = guard.requireActiveTenant();
        return events.subscribe(ctx.tenantId());
    }
}
