package com.reviewbot.common.outbox;

import com.reviewbot.common.persistence.OutboxEntity;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ATTEMPTS = 8;

    private final EntityManager entityManager;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectProvider<MeterRegistry> meters;

    public OutboxRelay(EntityManager entityManager, KafkaTemplate<String, String> kafkaTemplate,
                       ObjectProvider<MeterRegistry> meters) {
        this.entityManager = entityManager;
        this.kafkaTemplate = kafkaTemplate;
        this.meters = meters;
    }

    @Scheduled(fixedDelayString = "${reviewbot.outbox.delay-ms:500}")
    @Transactional
    public void relay() {
        @SuppressWarnings("unchecked")
        List<OutboxEntity> rows = entityManager.createNativeQuery("""
                        SELECT * FROM outbox
                        WHERE status = 'PENDING' AND next_attempt_at <= now()
                        ORDER BY created_at
                        LIMIT 20
                        FOR UPDATE SKIP LOCKED
                        """, OutboxEntity.class)
                .getResultList();
        for (OutboxEntity row : rows) {
            publish(row);
        }
    }

    private void publish(OutboxEntity row) {
        try {
            kafkaTemplate.send(row.getTopic(), row.getMessageKey(), row.getPayload()).get(5, TimeUnit.SECONDS);
            row.setStatus("PUBLISHED");
            row.setPublishedAt(Instant.now());
            row.setLastError(null);
        } catch (Exception ex) {
            int attempt = row.getAttempt() + 1;
            row.setAttempt(attempt);
            row.setLastError(trim(ex));
            if (attempt >= MAX_ATTEMPTS) {
                row.setStatus("DEAD");
                meters.ifAvailable(registry -> registry.counter("reviewbot.outbox.dead", "topic", row.getTopic()).increment());
                log.error("outbox message moved to dead state id={} topic={}", row.getId(), row.getTopic(), ex);
            } else {
                long delaySeconds = Math.min(60, 1L << Math.min(attempt, 6));
                row.setNextAttemptAt(Instant.now().plusSeconds(delaySeconds));
                log.warn("outbox publish failed id={} topic={} attempt={} nextDelay={}s",
                        row.getId(), row.getTopic(), attempt, delaySeconds);
            }
        }
    }

    private static String trim(Exception ex) {
        String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
