package com.nexus.shared.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Polls unpublished outbox records and relays them to Apache Kafka.
 */
@Component
@ConditionalOnProperty(name = "nexus.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxEventRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public OutboxRelayScheduler(OutboxEventRepository outboxRepository, KafkaTemplate<String, String> kafkaTemplate) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Scheduled(fixedDelayString = "${nexus.outbox.relay.interval-ms:1000}")
    @Transactional
    public void relayPendingEvents() {
        List<OutboxEventEntity> batch = outboxRepository.findByPublishedAtIsNullOrderByOccurredAtAsc(PageRequest.of(0, 50));
        for (OutboxEventEntity event : batch) {
            try {
                kafkaTemplate.send(event.getTopic(), event.getAggregateId().toString(), event.getPayload()).get();
                event.setPublishedAt(Instant.now());
                outboxRepository.save(event);
            } catch (Exception ex) {
                event.setRetryCount(event.getRetryCount() + 1);
                outboxRepository.save(event);
                log.warn("Outbox relay failed for event {} (attempt {}): {}",
                        event.getId(), event.getRetryCount(), ex.getMessage());
            }
        }
    }
}
