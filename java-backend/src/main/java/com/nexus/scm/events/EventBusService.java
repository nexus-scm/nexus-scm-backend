package com.nexus.scm.events;

import com.nexus.scm.core.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class EventBusService {
    private static final Logger log = LoggerFactory.getLogger(EventBusService.class);
    private static final int MAX_ATTEMPTS = 3;

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final boolean kafkaEnabled;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public EventBusService(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${app.kafka.enabled:false}") boolean kafkaEnabled
    ) {
        this.jdbc = jdbc;
        this.kafkaTemplate = kafkaTemplate;
        this.kafkaEnabled = kafkaEnabled;
    }

    /**
     * Transactional Outbox write: executes inside the caller's DB transaction.
     */
    public Map<String, Object> enqueueOutbox(
            String tenantId,
            String topic,
            String partitionKey,
            String eventType,
            String sourceModule,
            String summary,
            Map<String, Object> payload
    ) {
        String id = UUID.randomUUID().toString();
        String eventId = "evt-" + UUID.randomUUID().toString().substring(0, 12);
        Map<String, Object> body = new LinkedHashMap<>(payload == null ? Map.of() : payload);
        String jsonPayload = JsonUtils.toJson(body);

        jdbc.update(
                "INSERT INTO domain_events (id, event_id, tenant_id, topic, partition_key, event_type, source_module, summary, payload, status, attempts) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'PENDING', 0)",
                id, eventId, tenantId, topic, partitionKey, eventType, sourceModule, summary, jsonPayload
        );

        Map<String, Object> eventEnvelope = new LinkedHashMap<>();
        eventEnvelope.put("id", id);
        eventEnvelope.put("eventId", eventId);
        eventEnvelope.put("tenantId", tenantId);
        eventEnvelope.put("topic", topic);
        eventEnvelope.put("partitionKey", partitionKey);
        eventEnvelope.put("eventType", eventType);
        eventEnvelope.put("sourceModule", sourceModule);
        eventEnvelope.put("summary", summary);
        eventEnvelope.put("payload", body);
        eventEnvelope.put("status", kafkaEnabled ? "PENDING" : "PUBLISHED");
        eventEnvelope.put("timestamp", Instant.now().toString());

        if (!kafkaEnabled) {
            jdbc.update(
                    "UPDATE domain_events SET status = 'PUBLISHED', published_at = NOW(), attempts = 1 WHERE id = ?",
                    id
            );
            broadcastSse(tenantId, eventEnvelope);
            dispatchWebhooksAsync(tenantId, eventType, eventEnvelope);
        }
        return eventEnvelope;
    }

    /**
     * Scheduled Outbox relay publishing PENDING rows to Apache Kafka with DLQ fallback after 3 attempts.
     */
    @Scheduled(fixedDelayString = "${app.kafka.outbox-poll-ms:3000}")
    public void relayPendingEvents() {
        if (!kafkaEnabled) return;
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, event_id, tenant_id, topic, partition_key, event_type, source_module, summary, payload, attempts " +
                        "FROM domain_events WHERE status = 'PENDING' ORDER BY created_at ASC LIMIT 50"
        );
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("id"));
            String tenantId = String.valueOf(row.get("tenant_id"));
            String topic = String.valueOf(row.get("topic"));
            String key = String.valueOf(row.get("partition_key"));
            int attempts = (row.get("attempts") instanceof Number n ? n.intValue() : 0) + 1;

            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("id", id);
            envelope.put("eventId", row.get("event_id"));
            envelope.put("tenantId", tenantId);
            envelope.put("topic", topic);
            envelope.put("partitionKey", key);
            envelope.put("eventType", row.get("event_type"));
            envelope.put("sourceModule", row.get("source_module"));
            envelope.put("summary", row.get("summary"));
            envelope.put("payload", JsonUtils.readMap(row.get("payload")));
            envelope.put("timestamp", Instant.now().toString());

            try {
                kafkaTemplate.send(topic, key, JsonUtils.toJson(envelope)).get();
                jdbc.update(
                        "UPDATE domain_events SET status = 'PUBLISHED', published_at = NOW(), attempts = ?, last_error = NULL WHERE id = ?",
                        attempts, id
                );
                markProcessed(String.valueOf(row.get("event_id")), "nexus-outbox-relay");
                broadcastSse(tenantId, envelope);
                dispatchWebhooksAsync(tenantId, String.valueOf(row.get("event_type")), envelope);
            } catch (Exception ex) {
                String nextStatus = attempts >= MAX_ATTEMPTS ? "DLQ" : "PENDING";
                jdbc.update(
                        "UPDATE domain_events SET status = ?, attempts = ?, last_error = ? WHERE id = ?",
                        nextStatus, attempts, ex.getMessage(), id
                );
                log.warn("Outbox relay failed for {} (attempt {}, status={}): {}", id, attempts, nextStatus, ex.getMessage());
            }
        }
    }

    public boolean markProcessed(String eventId, String consumerGroup) {
        int updated = jdbc.update(
                "INSERT INTO processed_events (id, event_id, consumer_group) VALUES (?, ?, ?) " +
                        "ON CONFLICT (event_id, consumer_group) DO NOTHING",
                UUID.randomUUID().toString(), eventId, consumerGroup
        );
        return updated > 0;
    }

    public SseEmitter subscribe(String tenantId) {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.computeIfAbsent(tenantId, k -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> removeEmitter(tenantId, emitter));
        emitter.onTimeout(() -> removeEmitter(tenantId, emitter));
        emitter.onError(e -> removeEmitter(tenantId, emitter));
        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("tenantId", tenantId, "status", "STREAM_ACTIVE", "timestamp", Instant.now().toString())));
        } catch (Exception ignored) {
            removeEmitter(tenantId, emitter);
        }
        return emitter;
    }

    public void broadcastSse(String tenantId, Map<String, Object> eventEnvelope) {
        List<SseEmitter> list = emitters.get(tenantId);
        if (list == null || list.isEmpty()) return;
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event()
                        .name(String.valueOf(eventEnvelope.getOrDefault("eventType", "domain.event")))
                        .data(eventEnvelope));
            } catch (Exception e) {
                removeEmitter(tenantId, emitter);
            }
        }
    }

    private void removeEmitter(String tenantId, SseEmitter emitter) {
        List<SseEmitter> list = emitters.get(tenantId);
        if (list != null) {
            list.remove(emitter);
        }
    }

    @Async
    public void dispatchWebhooksAsync(String tenantId, String eventType, Map<String, Object> envelope) {
        List<Map<String, Object>> hooks = jdbc.queryForList(
                "SELECT id, url, events, secret, status FROM webhooks WHERE tenant_id = ? AND status = 'ACTIVE'",
                tenantId
        );
        for (Map<String, Object> hook : hooks) {
            List<String> subscribed = JsonUtils.readStringList(hook.get("events"));
            if (!subscribed.isEmpty() && !subscribed.contains("*") && !subscribed.contains(eventType)) {
                continue;
            }
            String url = String.valueOf(hook.get("url"));
            if (!isSafeWebhookUrl(url)) {
                log.warn("Skipping unsafe webhook URL blocked by SSRF guard: {}", url);
                continue;
            }
            String hookId = String.valueOf(hook.get("id"));
            String secret = String.valueOf(hook.get("secret"));
            String payload = JsonUtils.toJson(envelope);
            long start = System.currentTimeMillis();
            try {
                String sig = hmacSha256(secret, payload);
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .header("X-Nexus-Event", eventType)
                        .header("X-Nexus-Signature", "sha256=" + sig)
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                int latency = (int) (System.currentTimeMillis() - start);
                boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
                jdbc.update(
                        "UPDATE webhooks SET latency_ms = ?, last_status_code = ?, last_delivered_at = NOW(), " +
                                "failure_count = CASE WHEN ? THEN 0 ELSE failure_count + 1 END WHERE id = ?",
                        latency, resp.statusCode(), ok, hookId
                );
            } catch (Exception ex) {
                jdbc.update("UPDATE webhooks SET failure_count = failure_count + 1 WHERE id = ?", hookId);
            }
        }
    }

    /**
     * Strict SSRF blocklist rejecting non-HTTP(S), localhost, loopback, link-local, metadata, and RFC-1918 private ranges.
     */
    public static boolean isSafeWebhookUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return false;
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!"https".equals(scheme) && !"http".equals(scheme)) return false;
            String host = uri.getHost();
            if (host == null || host.isBlank()) return false;
            String lower = host.toLowerCase();
            if (lower.equals("localhost") || lower.endsWith(".local") || lower.endsWith(".internal")
                    || lower.equals("metadata.google.internal") || lower.equals("169.254.169.254")) {
                return false;
            }
            InetAddress[] addrs = InetAddress.getAllByName(host);
            for (InetAddress addr : addrs) {
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
                    return false;
                }
                byte[] b = addr.getAddress();
                if (b.length == 4) {
                    int b0 = b[0] & 0xFF;
                    int b1 = b[1] & 0xFF;
                    if (b0 == 10 || b0 == 127 || b0 == 0) return false;
                    if (b0 == 172 && b1 >= 16 && b1 <= 31) return false;
                    if (b0 == 192 && b1 == 168) return false;
                    if (b0 == 169 && b1 == 254) return false;
                    if (b0 == 100 && b1 >= 64 && b1 <= 127) return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String hmacSha256(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 failed", e);
        }
    }
}
