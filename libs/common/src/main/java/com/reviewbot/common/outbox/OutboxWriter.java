package com.reviewbot.common.outbox;

import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.persistence.OutboxEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class OutboxWriter {
    private final EntityManager entityManager;

    public OutboxWriter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional
    public UUID enqueue(String topic, String key, Object event, Map<String, String> headers) {
        OutboxEntity row = new OutboxEntity();
        row.setId(UUID.randomUUID());
        row.setTopic(topic);
        row.setMessageKey(key);
        row.setPayload(Jsons.write(event));
        row.setHeaders(headers == null || headers.isEmpty() ? null : Jsons.write(headers));
        row.setStatus("PENDING");
        row.setAttempt(0);
        row.setNextAttemptAt(Instant.now());
        row.setCreatedAt(Instant.now());
        entityManager.persist(row);
        return row.getId();
    }
}
