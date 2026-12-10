package com.nexus;

import com.nexus.shared.events.EventEnvelope;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class Phase0KernelUnitTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void tenantContextIsolatesAndClears() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        TenantContext.set(tenantId, userId, "ops@nexus.io", false, null);

        assertEquals(tenantId, TenantContext.requireTenantId());
        assertEquals("ops@nexus.io", TenantContext.getUsername());
        assertNotNull(TenantContext.getCorrelationId());

        TenantContext.clear();
        assertThrows(IllegalStateException.class, TenantContext::requireTenantId);
    }

    @Test
    void eventEnvelopeCarriesRequiredKafkaMetadata() {
        UUID tenantId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        EventEnvelope<String> env = new EventEnvelope<>(
                UUID.randomUUID(),
                "OrderCreated",
                1,
                tenantId,
                orderId,
                UUID.randomUUID(),
                null,
                Instant.now(),
                "{\"orderNumber\":\"ORD-100\"}"
        );

        assertEquals(tenantId, env.tenantId());
        assertEquals(orderId, env.aggregateId());
        assertEquals("nexus.order.events.v1", KafkaTopics.ORDER_EVENTS_V1);
    }
}
