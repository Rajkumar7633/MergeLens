package com.reviewbot.gateway;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.event.PrReceivedEvent;
import com.reviewbot.common.event.ReviewCommandEvent;
import com.reviewbot.common.idempotency.IdempotencyService;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.outbox.OutboxWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

@Service
public class WebhookIngress {
    private final ReviewBotProperties properties;
    private final IdempotencyService idempotency;
    private final OutboxWriter outbox;
    private final DeliveryDeduper deduper;

    public WebhookIngress(ReviewBotProperties properties, IdempotencyService idempotency,
                          OutboxWriter outbox, DeliveryDeduper deduper) {
        if ("app".equalsIgnoreCase(properties.getGithub().getMode())
                && (properties.getWebhookSecret().length() < 32 || "dev-webhook-secret".equals(properties.getWebhookSecret()))) {
            throw new IllegalArgumentException("GitHub App mode requires a GITHUB_WEBHOOK_SECRET of at least 32 characters");
        }
        this.properties = properties;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.deduper = deduper;
    }

    public enum Result {
        ACCEPTED, DUPLICATE, IGNORED
    }

    @Transactional
    public Result accept(String githubEvent, String deliveryId, byte[] body) {
        if (deliveryId == null || deliveryId.isBlank()) {
            throw new IllegalArgumentException("X-GitHub-Delivery is required");
        }
        Optional<Object> parsed = GithubEventParser.parse(githubEvent, body);
        if (parsed.isEmpty()) {
            idempotency.claimWebhook(deliveryId, null, null, null, githubEvent);
            return Result.IGNORED;
        }
        Object event = parsed.get();
        if (event instanceof PrReceivedEvent pr) {
            String deliveryKey = "delivery:" + deliveryId;
            String commitKey = "commit:" + pr.repo() + ":" + pr.prNumber() + ":" + pr.headSha() + ":" + pr.action();
            if (deduper.alreadySeen(deliveryKey) || deduper.alreadySeen(commitKey)) {
                boolean inserted = idempotency.claimWebhook(deliveryId, pr.repo(), pr.prNumber(), pr.headSha(), pr.action());
                if (!inserted) {
                    return Result.DUPLICATE;
                }
            } else if (!idempotency.claimWebhook(deliveryId, pr.repo(), pr.prNumber(), pr.headSha(), pr.action())) {
                deduper.remember(deliveryKey);
                deduper.remember(commitKey);
                return Result.DUPLICATE;
            }
            PrReceivedEvent stamped = new PrReceivedEvent(pr.eventId(), deliveryId, pr.repo(), pr.prNumber(), pr.headSha(),
                    pr.baseSha(), pr.action(), pr.title(), pr.installationId(), pr.occurredAt(), pr.headBranch());
            outbox.enqueue(KafkaTopics.PR_EVENTS, KafkaTopics.prKey(pr.repo(), pr.prNumber()), stamped,
                    Map.of("event-id", pr.eventId().toString()));
            deduper.remember(deliveryKey);
            deduper.remember(commitKey);
            return Result.ACCEPTED;
        }
        ReviewCommandEvent command = (ReviewCommandEvent) event;
        if (!idempotency.claimWebhook(deliveryId, command.repo(), command.prNumber(), "comment", command.commentId())) {
            return Result.DUPLICATE;
        }
        ReviewCommandEvent stamped = new ReviewCommandEvent(command.eventId(), deliveryId, command.repo(), command.prNumber(),
                command.commentId(), command.body(), command.author(), command.occurredAt());
        outbox.enqueue(KafkaTopics.REVIEW_COMMANDS, KafkaTopics.prKey(command.repo(), command.prNumber()), stamped,
                Map.of("event-id", command.eventId().toString()));
        deduper.remember("delivery:" + deliveryId);
        return Result.ACCEPTED;
    }

    public String secret() {
        return properties.getWebhookSecret();
    }
}
