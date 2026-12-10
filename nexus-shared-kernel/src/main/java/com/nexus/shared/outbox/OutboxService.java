package com.nexus.shared.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.shared.events.EventEnvelope;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(OutboxEventRepository outboxRepository, ObjectMapper objectMapper) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> UUID enqueue(String topic, String eventType, UUID aggregateId, T payload) {
        UUID eventId = UUID.randomUUID();
        UUID tenantId = TenantContext.getTenantId();
        UUID correlationId = TenantContext.getCorrelationId();
        Instant now = Instant.now();

        EventEnvelope<T> envelope = new EventEnvelope<>(
                eventId,
                eventType,
                1,
                tenantId,
                aggregateId,
                correlationId,
                null,
                now,
                payload
        );

        OutboxEventEntity entity = new OutboxEventEntity();
        entity.setId(eventId);
        entity.setTenantId(tenantId);
        entity.setTopic(topic);
        entity.setAggregateId(aggregateId);
        entity.setEventType(eventType);
        entity.setCorrelationId(correlationId);
        entity.setOccurredAt(now);
        try {
            entity.setPayload(objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox event payload", e);
        }
        outboxRepository.save(entity);
        return eventId;
    }
}
