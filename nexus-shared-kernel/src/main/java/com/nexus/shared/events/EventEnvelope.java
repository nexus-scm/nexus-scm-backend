package com.nexus.shared.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Canonical Kafka event envelope across all Nexus SCM Cloud domains.
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int eventVersion,
        UUID tenantId,
        UUID aggregateId,
        UUID correlationId,
        UUID causationId,
        Instant occurredAt,
        T payload
) {
}
