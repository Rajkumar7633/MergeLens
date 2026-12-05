package com.reviewbot.feedback;

import com.fasterxml.jackson.databind.JsonNode;
import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.event.ReviewDecisionEvent;
import com.reviewbot.common.idempotency.IdempotencyService;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.persistence.AgentStatEntity;
import com.reviewbot.common.persistence.AgentStatRepository;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.common.persistence.FeedbackEntity;
import com.reviewbot.common.persistence.FeedbackRepository;
import com.reviewbot.common.persistence.FindingEntity;
import com.reviewbot.common.persistence.FindingRepository;
import com.reviewbot.common.persistence.PullRequestEntity;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.RepoRuleRepository;
import com.reviewbot.common.persistence.ReviewRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class FeedbackService {
    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);
    private final FindingRepository findings;
    private final DecisionRepository decisions;
    private final IdempotencyService idempotency;
    private final FeedbackRepository feedback;
    private final AgentStatRepository stats;
    private final ReviewRunRepository runs;
    private final PullRequestRepository pullRequests;
    private final RepoRuleRepository rules;
    private final ReviewBotProperties properties;
    private final ObjectProvider<StringRedisTemplate> redis;

    public FeedbackService(FindingRepository findings, DecisionRepository decisions, IdempotencyService idempotency,
                           FeedbackRepository feedback, AgentStatRepository stats,
                           ReviewRunRepository runs, PullRequestRepository pullRequests, RepoRuleRepository rules,
                           ReviewBotProperties properties, ObjectProvider<StringRedisTemplate> redis) {
        this.findings = findings;
        this.decisions = decisions;
        this.idempotency = idempotency;
        this.feedback = feedback;
        this.stats = stats;
        this.runs = runs;
        this.pullRequests = pullRequests;
        this.rules = rules;
        this.properties = properties;
        this.redis = redis;
    }

    @KafkaListener(topics = KafkaTopics.REVIEW_DECISIONS, groupId = "feedback")
    @Transactional
    public void onDecision(String payload) {
        ReviewDecisionEvent event = Jsons.read(payload, ReviewDecisionEvent.class);
        if (!idempotency.claim("finding-feedback", event.decisionId().toString()) || feedback.existsByDecisionId(event.decisionId())) {
            return;
        }
        JsonNode selected = decisions.findById(event.decisionId()).map(decision -> decision.getFindingFeedback())
                .map(value -> Jsons.read(value, JsonNode.class)).orElse(null);
        boolean wholeDraftHelpful = !"DISMISS".equals(event.action());
        PullRequestEntity pr = runs.findById(event.runId())
                .flatMap(run -> pullRequests.findById(run.getPrId()))
                .orElse(null);
        String repo = pr == null ? "unknown" : pr.getRepo();
        for (FindingEntity finding : findings.findByRunId(event.runId())) {
            JsonNode choice = selected == null ? null : selected.get(finding.getId().toString());
            if (selected != null && choice == null) {
                continue;
            }
            boolean helpful = choice == null ? wholeDraftHelpful : choice.asBoolean();
            FeedbackEntity row = new FeedbackEntity();
            row.setId(UUID.randomUUID());
            row.setFindingId(finding.getId());
            row.setDecisionId(event.decisionId());
            row.setHelpful(helpful);
            row.setCreatedAt(Instant.now());
            feedback.save(row);
            AgentStatEntity stat = stats.findByRepoAndAgentAndCategory(repo, finding.getAgent(), finding.getCategory())
                    .orElseGet(AgentStatEntity::new);
            if (stat.getId() == null) {
                stat.setId(UUID.randomUUID());
                stat.setRepo(repo);
                stat.setAgent(finding.getAgent());
                stat.setCategory(finding.getCategory());
            }
            if (helpful) {
                stat.setAccepted(stat.getAccepted() + 1);
            } else {
                stat.setDismissed(stat.getDismissed() + 1);
            }
            stat.setUpdatedAt(Instant.now());
            stats.save(stat);
            writeThreshold(repo, stat);
        }
        log.info("recorded feedback for decision {}", event.decisionId());
    }

    private void writeThreshold(String repo, AgentStatEntity stat) {
        long total = stat.getAccepted() + stat.getDismissed();
        if (total < 5 || !properties.getRedis().isEnabled()) {
            return;
        }
        if (rules.findByRepo(repo).map(rule -> Jsons.read(rule.getRules(), JsonNode.class).has("minConfidence")).orElse(false)) {
            return;
        }
        double acceptRate = stat.getAccepted() / (double) total;
        double threshold = acceptRate < 0.3 ? 0.85 : 0.0;
        StringRedisTemplate template = redis.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            template.opsForValue().set("threshold:" + repo + ":" + stat.getAgent() + ":" + stat.getCategory(),
                    Double.toString(threshold));
        } catch (RuntimeException ex) {
            log.warn("could not write learned threshold for {}", stat.getCategory());
        }
    }
}
