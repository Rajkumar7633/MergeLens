package com.reviewbot.orchestrator;

import com.reviewbot.agent.LlmClient;
import com.reviewbot.agent.HeuristicLlmClient;
import com.reviewbot.common.model.LocalReview;
import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.event.AgentResultEvent;
import com.reviewbot.common.event.AgentTaskEvent;
import com.reviewbot.common.event.DeadlineFiredEvent;
import com.reviewbot.common.event.PlanCreatedEvent;
import com.reviewbot.common.event.PrReceivedEvent;
import com.reviewbot.common.event.ReviewCommandEvent;
import com.reviewbot.common.event.ReviewCompletedEvent;
import com.reviewbot.common.event.ReviewDecisionEvent;
import com.reviewbot.common.event.TaskPayload;
import com.reviewbot.common.idempotency.IdempotencyService;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.AgentType;
import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.model.Severity;
import com.reviewbot.common.model.TaskStatus;
import com.reviewbot.common.model.VerificationStatus;
import com.reviewbot.common.outbox.OutboxWriter;
import com.reviewbot.common.persistence.AgentStatRepository;
import com.reviewbot.common.persistence.AgentTaskEntity;
import com.reviewbot.common.persistence.AgentTaskRepository;
import com.reviewbot.common.persistence.DecisionEntity;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.common.persistence.FindingEntity;
import com.reviewbot.common.persistence.FindingEvidenceRepository;
import com.reviewbot.common.persistence.FindingRepository;
import com.reviewbot.common.persistence.PullRequestEntity;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.RepoRuleRepository;
import com.reviewbot.common.persistence.ReviewDraftEntity;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunEntity;
import com.reviewbot.common.persistence.ReviewRunRepository;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.GithubException;
import com.reviewbot.github.GithubNotFoundException;
import com.reviewbot.common.model.DraftFindingSnapshot;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.yaml.snakeyaml.error.YAMLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class RunService {
    private static final Logger log = LoggerFactory.getLogger(RunService.class);
    private final TransactionTemplate tx;
    private final IdempotencyService idempotency;
    private final OutboxWriter outbox;
    private final PullRequestRepository pullRequests;
    private final ReviewRunRepository runs;
    private final AgentTaskRepository tasks;
    private final FindingRepository findings;
    private final FindingEvidenceRepository evidence;
    private final ReviewDraftRepository drafts;
    private final DecisionRepository decisions;
    private final RepoRuleRepository rules;
    private final AgentStatRepository stats;
    private final GithubClient github;
    private final LlmClient llm;
    private final ChangePlanner planner;
    private final DiffChunker chunker;
    private final FindingAggregator aggregator;
    private final ReviewBotProperties properties;
    private final ObjectProvider<StringRedisTemplate> redis;
    private final boolean githubChecks;

    public RunService(PlatformTransactionManager transactionManager, IdempotencyService idempotency, OutboxWriter outbox,
                      PullRequestRepository pullRequests, ReviewRunRepository runs, AgentTaskRepository tasks,
                      FindingRepository findings, FindingEvidenceRepository evidence, ReviewDraftRepository drafts,
                      DecisionRepository decisions, RepoRuleRepository rules,
                      AgentStatRepository stats, GithubClient github, LlmClient llm, ChangePlanner planner, DiffChunker chunker,
                      FindingAggregator aggregator, ReviewBotProperties properties,
                      ObjectProvider<StringRedisTemplate> redis,
                      @Value("${REVIEWBOT_GITHUB_CHECKS_ENABLED:false}") boolean githubChecks) {
        this.tx = new TransactionTemplate(transactionManager);
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.pullRequests = pullRequests;
        this.runs = runs;
        this.tasks = tasks;
        this.findings = findings;
        this.evidence = evidence;
        this.drafts = drafts;
        this.decisions = decisions;
        this.rules = rules;
        this.stats = stats;
        this.github = github;
        this.llm = llm;
        this.planner = planner;
        this.chunker = chunker;
        this.aggregator = aggregator;
        this.properties = properties;
        this.redis = redis;
        this.githubChecks = githubChecks;
    }

    public void onPullRequest(PrReceivedEvent event) {
        if (LocalReview.isLocal(event.prNumber())) {
            processLocalPatch(event);
            return;
        }
        if (!event.headSha().equals(github.getHeadSha(event.repo(), event.prNumber()))) {
            log.info("ignored an outdated delivery for {}#{} at {}", event.repo(), event.prNumber(), event.headSha());
            return;
        }
        UUID runId = tx.execute(status -> prepare(event));
        if (runId == null) {
            return;
        }
        MDC.put("runId", runId.toString());
        try {
            String diff = loadDiff(event);
            ReviewRules repoRules = loadRules(event);
            ChangePlanner.ReviewPlan plan = planner.plan(diff, llm);
            tx.executeWithoutResult(status -> fanOut(runId, event, diff, plan, repoRules));
            log.info("planned run {} agents {}", runId, plan.agents());
        } catch (RuntimeException ex) {
            tx.executeWithoutResult(status -> fail(runId, ex));
            log.error("planning failed for run {}", runId, ex);
        } finally {
            MDC.remove("runId");
        }
    }

    private void processLocalPatch(PrReceivedEvent event) {
        if (!LocalReview.REPOSITORY.equals(event.repo()) || !LocalReview.ACTION.equals(event.action())) {
            throw new IllegalArgumentException("Invalid local patch event");
        }
        tx.executeWithoutResult(status -> {
            var run = runs.findForUpdate(event.eventId()).orElseThrow();
            if (run.getStatus() != RunStatus.PLANNING) return;
            var pr = pullRequests.findById(run.getPrId()).orElseThrow();
            if (pr.getPrNumber() != event.prNumber() || !pr.getHeadSha().equals(event.headSha())) {
                throw new IllegalArgumentException("Local patch event does not match the saved review");
            }
            String diff = runs.findReviewPatch(run.getId()).orElseThrow();
            fanOut(run.getId(), event, diff, planner.plan(diff, new HeuristicLlmClient(List.of())), ReviewRules.defaults());
        });
    }

    public void onResult(AgentResultEvent event) {
        MDC.put("runId", event.runId().toString());
        try {
            tx.executeWithoutResult(status -> {
                if (!idempotency.claim("orchestrator-result", event.eventId().toString())) {
                    return;
                }
                if ("WHY".equals(event.status())) {
                    appendWhy(event);
                }
                runs.findForUpdate(event.runId()).ifPresent(run -> {
                    run.setTokensUsed(run.getTokensUsed() + Math.max(0, event.tokens()));
                    if (event.reducedConfidence()) {
                        run.setReducedConfidence(true);
                    }
                    run.setUpdatedAt(Instant.now());
                });
                advance(event.runId());
            });
        } finally {
            MDC.remove("runId");
        }
    }

    public void onCompleted(ReviewCompletedEvent event) {
        MDC.put("runId", event.runId().toString());
        try {
            tx.executeWithoutResult(status -> aggregate(event));
        } finally {
            MDC.remove("runId");
        }
    }

    public void onDeadline(DeadlineFiredEvent event) {
        tx.executeWithoutResult(status -> {
            if (!idempotency.claim("orchestrator-deadline", event.eventId().toString())) {
                return;
            }
            ReviewRunEntity run = runs.findForUpdate(event.runId()).orElse(null);
            if (run == null || (run.getStatus() != RunStatus.RUNNING && run.getStatus() != RunStatus.VERIFYING
                    && run.getStatus() != RunStatus.PLANNING)) {
                return;
            }
            if (run.getDeadlineAt().isAfter(event.occurredAt())) {
                return;
            }
            for (AgentTaskEntity task : tasks.findByRunIdAndStatusIn(run.getId(), List.of(TaskStatus.PENDING, TaskStatus.RUNNING))) {
                task.setStatus(TaskStatus.TIMED_OUT);
                task.setLeaseOwner(null);
                task.setLeaseUntil(null);
                task.setUpdatedAt(Instant.now());
            }
            List<String> unfinished = unfinishedAgents(run.getId());
            run.setStatus(RunStatus.PARTIAL);
            run.setUnfinishedAgents(String.join(",", unfinished));
            run.setUpdatedAt(Instant.now());
            publishCompleted(run, RunStatus.PARTIAL, unfinished);
            log.info("run {} reached deadline unfinished {}", run.getId(), unfinished);
        });
    }

    public void onCommand(ReviewCommandEvent event) {
        tx.executeWithoutResult(status -> {
            if (!idempotency.claim("orchestrator-command", event.eventId().toString())) {
                return;
            }
            if (event.body() == null || !event.body().toLowerCase().contains("why")) {
                return;
            }
            PullRequestEntity pr = pullRequests.findByRepoAndPrNumber(event.repo(), event.prNumber()).orElse(null);
            if (pr == null) {
                return;
            }
            ReviewRunEntity run = runs.findByPrIdAndHeadSha(pr.getId(), pr.getHeadSha()).orElse(null);
            if (run == null) {
                return;
            }
            List<FindingEntity> found = findings.findByRunId(run.getId());
            if (found.isEmpty()) {
                return;
            }
            FindingEntity finding = found.getFirst();
            createTask(run, AgentType.SECURITY, tasks.findByRunId(run.getId()).size() + 1,
                    new TaskPayload(pr.getRepo(), pr.getPrNumber(), pr.getHeadSha(), finding.getFile(),
                            finding.getMessage(), "why", finding.getId().toString()));
        });
    }

    @Scheduled(fixedDelayString = "${reviewbot.deadline.poll-ms:5000}")
    public void fireDeadlines() {
        tx.executeWithoutResult(status -> {
            List<ReviewRunEntity> due = runs.findByStatusInAndDeadlineFiredFalseAndDeadlineAtBefore(
                    List.of(RunStatus.RUNNING, RunStatus.VERIFYING, RunStatus.PLANNING), Instant.now());
            for (ReviewRunEntity run : due) {
                run.setDeadlineFired(true);
                run.setUpdatedAt(Instant.now());
                outbox.enqueue(KafkaTopics.REVIEW_DEADLINES, run.getId().toString(),
                        new DeadlineFiredEvent(UUID.randomUUID(), run.getId(), Instant.now()),
                        Map.of("event-id", UUID.randomUUID().toString()));
            }
        });
    }

    private UUID prepare(PrReceivedEvent event) {
        if (!idempotency.claim("orchestrator-pr", event.eventId().toString())) {
            return null;
        }
        Instant now = Instant.now();
        PullRequestEntity pr = pullRequests.findForUpdate(event.repo(), event.prNumber()).orElseGet(PullRequestEntity::new);
        if (pr.getId() == null) {
            pr.setId(UUID.randomUUID());
            pr.setCreatedAt(now);
            pr.setRepo(event.repo());
            pr.setPrNumber(event.prNumber());
        }
        pr.setHeadSha(event.headSha());
        pr.setBaseSha(event.baseSha());
        pr.setTitle(event.title());
        if (event.headBranch() != null) pr.setHeadBranch(event.headBranch());
        pr.setStatus("OPEN");
        pr.setInstallationId(event.installationId());
        pr.setUpdatedAt(now);
        pullRequests.save(pr);
        for (ReviewDraftEntity older : drafts.findOlderPendingDrafts(pr.getId(), pr.getHeadSha())) {
            older.setStatus(DraftStatus.SUPERSEDED);
            older.setUpdatedAt(now);
            ReviewRunEntity olderRun = runs.findById(older.getRunId()).orElseThrow();
            olderRun.setStatus(RunStatus.SUPERSEDED);
            olderRun.setUpdatedAt(now);
        }
        Optional<ReviewRunEntity> existing = runs.findByPrIdAndHeadSha(pr.getId(), event.headSha());
        if (existing.isPresent()) {
            return existing.get().getStatus() == RunStatus.PLANNING ? existing.get().getId() : null;
        }
        ReviewRunEntity run = new ReviewRunEntity();
        run.setId(UUID.randomUUID());
        run.setPrId(pr.getId());
        run.setHeadSha(event.headSha());
        run.setStatus(RunStatus.PLANNING);
        run.setStartedAt(now);
        run.setUpdatedAt(now);
        run.setDeadlineAt(now.plusSeconds(properties.getDeadline().getSeconds()));
        if (githubChecks && "app".equalsIgnoreCase(properties.getGithub().getMode())) {
            runs.saveAndFlush(run);
            runs.queueGithubCheck(run.getId());
        } else {
            runs.save(run);
        }
        return run.getId();
    }

    private void fanOut(UUID runId, PrReceivedEvent event, String diff, ChangePlanner.ReviewPlan plan, ReviewRules repoRules) {
        ReviewRunEntity run = runs.findById(runId).orElseThrow();
        if (run.getStatus() != RunStatus.PLANNING) {
            return;
        }
        runs.saveReviewPatch(runId, diff);
        run.setPlan(Jsons.write(plan));
        run.setRules(repoRules.toJson());
        run.setReducedConfidence(plan.reducedConfidence());
        run.setUpdatedAt(Instant.now());
        List<DiffChunk> allChunks = chunker.chunk(diff, 12_000);
        List<DiffChunk> chunks = allChunks.stream().filter(chunk -> !repoRules.ignores(chunk.path())).toList();
        if (chunks.isEmpty() && !allChunks.isEmpty()) {
            publishCompleted(run, RunStatus.AGGREGATING, List.of());
            run.setStatus(RunStatus.AGGREGATING);
            return;
        }
        if (chunks.isEmpty()) {
            chunks = List.of(new DiffChunk("diff", diff == null ? "" : diff));
        }
        if (plan.agents().isEmpty()) {
            publishCompleted(run, RunStatus.AGGREGATING, List.of());
            run.setStatus(RunStatus.AGGREGATING);
            return;
        }
        for (AgentType agent : plan.agents()) {
            int index = 0;
            for (DiffChunk chunk : chunks) {
                createTask(run, agent, index++, new TaskPayload(event.repo(), event.prNumber(), event.headSha(),
                        chunk.path(), chunk.patch(), "review", null));
            }
        }
        run.setStatus(RunStatus.RUNNING);
        outbox.enqueue(KafkaTopics.REVIEW_PLAN, run.getId().toString(),
                new PlanCreatedEvent(UUID.randomUUID(), run.getId(), event.repo(), event.prNumber(), event.headSha(),
                        plan.agents().stream().map(AgentType::wireName).toList(), plan.reasoning(), Instant.now()),
                Map.of());
    }

    private void appendWhy(AgentResultEvent event) {
        tasks.findById(event.taskId()).ifPresent(task -> drafts.findByRunIdAndStatus(event.runId(), DraftStatus.PENDING_APPROVAL).ifPresent(draft -> {
            String answer = task.getCheckpoint() == null ? "" : Jsons.read(task.getCheckpoint(), String.class);
            draft.setBody(draft.getBody() + "\n\n### Why\n" + answer + "\n");
            draft.setUpdatedAt(Instant.now());
        }));
    }

    private void advance(UUID runId) {
        long open = tasks.countByRunIdAndStatusIn(runId, List.of(TaskStatus.PENDING, TaskStatus.RUNNING));
        if (open > 0) {
            return;
        }
        ReviewRunEntity run = runs.findById(runId).orElse(null);
        if (run == null) {
            return;
        }
        if (run.getStatus() == RunStatus.RUNNING) {
            var verifierTasks = tasks.findByRunId(runId).stream().filter(task -> "verifier".equals(task.getAgent())).toList();
            var scheduled = verifierTasks.stream().map(task -> Jsons.read(task.getPayload(), TaskPayload.class).findingId())
                    .collect(java.util.stream.Collectors.toSet());
            var needs = findings.findByRunId(runId).stream().filter(this::needsVerification)
                    .filter(finding -> !scheduled.contains(finding.getId().toString())).toList();
            if (!needs.isEmpty()) {
                PullRequestEntity pr = pullRequests.findById(run.getPrId()).orElseThrow();
                int index = verifierTasks.stream().mapToInt(AgentTaskEntity::getChunkIndex).max().orElse(-1) + 1;
                for (FindingEntity finding : needs) {
                    createTask(run, AgentType.VERIFIER, index++, new TaskPayload(pr.getRepo(), pr.getPrNumber(), run.getHeadSha(),
                            finding.getFile(), finding.getMessage(), "verify", finding.getId().toString()));
                }
                run.setStatus(RunStatus.VERIFYING);
                run.setUpdatedAt(Instant.now());
                return;
            }
        }
        if (run.getStatus() == RunStatus.RUNNING || run.getStatus() == RunStatus.VERIFYING) {
            List<String> unfinished = unfinishedAgents(runId);
            publishCompleted(run, RunStatus.AGGREGATING, unfinished);
            run.setStatus(RunStatus.AGGREGATING);
            run.setUpdatedAt(Instant.now());
        }
    }

    private List<String> unfinishedAgents(UUID runId) {
        return tasks.findByRunId(runId).stream()
                .filter(task -> task.getStatus() == TaskStatus.TIMED_OUT || task.getStatus() == TaskStatus.FAILED)
                .filter(task -> !"why".equals(Jsons.read(task.getPayload(), TaskPayload.class).kind()))
                .map(AgentTaskEntity::getAgent).distinct().sorted().toList();
    }

    private void aggregate(ReviewCompletedEvent event) {
        if (!idempotency.claim("orchestrator-completed", event.eventId().toString())) {
            return;
        }
        ReviewRunEntity run = runs.findById(event.runId()).orElse(null);
        if (run == null) {
            return;
        }
        PullRequestEntity pr = pullRequests.findForUpdate(run.getPrId()).orElseThrow();
        ReviewDraftEntity existing = drafts.findByRunId(run.getId()).orElse(null);
        if (existing != null && (existing.getStatus() != DraftStatus.RETRYING
                || (run.getStatus() != RunStatus.AGGREGATING && run.getStatus() != RunStatus.PARTIAL))) {
            return;
        }
        List<FindingEntity> found = findings.findByRunId(run.getId());
        var proof = evidence.findByFindingIdIn(found.stream().map(FindingEntity::getId).toList());
        List<String> unfinished = event.unfinishedAgents() == null ? List.of() : event.unfinishedAgents();
        ReviewRules runRules = ReviewRules.fromSnapshot(run.getRules());
        boolean currentHead = run.getHeadSha().equals(pr.getHeadSha());
        var learned = SuppressionPolicy.learnedFrom(stats.findByRepo(pr.getRepo()));
        FindingAggregator.Aggregated aggregated = aggregator.aggregate(found, proof, unfinished,
                new SuppressionPolicy(runRules, learned));
        String summary = aggregated.summary();
        if (run.isReducedConfidence()) {
            summary = summary + " Reduced confidence: the fallback model was used.";
        }
        ReviewDraftEntity draft = existing == null ? new ReviewDraftEntity() : existing;
        if (existing == null) {
            draft.setId(UUID.randomUUID());
            draft.setRunId(run.getId());
            draft.setCreatedAt(Instant.now());
        }
        draft.setSummary(summary);
        draft.setRecommendation(aggregated.recommendation());
        draft.setBody(aggregated.body());
        draft.setInlineComments(Jsons.write(aggregated.inlineComments()));
        draft.setFindingSnapshot(Jsons.write(new DraftFindingSnapshot(aggregated.snapshot(), unfinished, run.isReducedConfidence())));
        draft.setStatus(currentHead ? DraftStatus.PENDING_APPROVAL : DraftStatus.SUPERSEDED);
        draft.setFencingToken(run.getFencingToken());
        draft.setUpdatedAt(Instant.now());
        drafts.save(draft);
        run.setSummary(summary);
        run.setRecommendation(aggregated.recommendation());
        run.setStatus(currentHead ? RunStatus.PENDING_APPROVAL : RunStatus.SUPERSEDED);
        run.setUnfinishedAgents(unfinished.isEmpty() ? null : String.join(",", unfinished));
        run.setCompletedAt(Instant.now());
        run.setUpdatedAt(Instant.now());
        if (existing == null && currentHead && runRules.autoPostLow() && unfinished.isEmpty() && !run.isReducedConfidence() && !aggregated.findings().isEmpty()
                && aggregated.findings().stream().allMatch(finding -> finding.getSeverity().weight() <= Severity.LOW.weight())) {
            approve(draft, run, "review-bot:auto-low", DecisionAction.APPROVE, null, draft.getBody());
        }
        log.info("draft {} for run {} recommendation {}", draft.getId(), run.getId(), aggregated.recommendation());
    }

    private void approve(ReviewDraftEntity draft, ReviewRunEntity run, String actor, DecisionAction action, String reason, String body) {
        long token = run.getFencingToken() + 1;
        run.setFencingToken(token);
        draft.setFencingToken(token);
        draft.setStatus(DraftStatus.APPROVED);
        draft.setBody(body);
        draft.setUpdatedAt(Instant.now());
        run.setStatus(RunStatus.APPROVED);
        run.setUpdatedAt(Instant.now());
        DecisionEntity decision = new DecisionEntity();
        decision.setId(UUID.randomUUID());
        decision.setDraftId(draft.getId());
        decision.setRunId(run.getId());
        decision.setAction(action);
        decision.setReason(reason);
        decision.setEditedBody(body);
        decision.setActor(actor);
        decision.setFencingToken(token);
        decision.setCreatedAt(Instant.now());
        decisions.save(decision);
        outbox.enqueue(KafkaTopics.REVIEW_DECISIONS, run.getId().toString(),
                new ReviewDecisionEvent(UUID.randomUUID(), decision.getId(), draft.getId(), run.getId(),
                        action.name(), token, actor, decision.getCreatedAt()),
                Map.of("event-id", decision.getId().toString()));
    }

    private ReviewRules loadRules(PrReceivedEvent event) {
        ObjectNode admin = rules.findByRepo(event.repo())
                .map(rule -> ReviewRules.parseJson(rule.getRules()))
                .orElseGet(() -> ReviewRules.parseJson(null));
        ObjectNode repoFile = ReviewRules.parseJson(null);
        String ref = event.baseSha() == null || event.baseSha().isBlank() ? event.headSha() : event.baseSha();
        try {
            repoFile = ReviewRules.parseYaml(github.getFile(event.repo(), ref, ".review.yml"));
        } catch (GithubNotFoundException ex) {
            log.debug("no .review.yml in {} at {}", event.repo(), ref);
        } catch (GithubException | IllegalArgumentException | YAMLException ex) {
            log.warn("ignoring unreadable .review.yml in {} at {}: {}", event.repo(), ref, ex.getMessage());
        }
        return ReviewRules.merge(repoFile, admin);
    }

    private boolean needsVerification(FindingEntity finding) {
        if (finding.getVerification() != null && finding.getVerification() != VerificationStatus.UNVERIFIED) {
            return false;
        }
        return finding.getSeverity().weight() >= Severity.HIGH.weight() || finding.getConfidence() < 0.7;
    }

    private void createTask(ReviewRunEntity run, AgentType agent, int chunkIndex, TaskPayload payload) {
        boolean exists = tasks.findByRunId(run.getId()).stream()
                .anyMatch(task -> task.getAgent().equals(agent.wireName()) && task.getChunkIndex() == chunkIndex);
        if (exists) {
            return;
        }
        AgentTaskEntity task = new AgentTaskEntity();
        task.setId(UUID.randomUUID());
        task.setRunId(run.getId());
        task.setAgent(agent.wireName());
        task.setChunkIndex(chunkIndex);
        task.setStatus(TaskStatus.PENDING);
        task.setPayload(Jsons.write(payload));
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(Instant.now());
        tasks.save(task);
        AgentTaskEvent taskEvent = new AgentTaskEvent(UUID.randomUUID(), run.getId(), task.getId(), agent.wireName(),
                payload.repo(), payload.prNumber(), payload.headSha(), chunkIndex, Instant.now());
        outbox.enqueue(KafkaTopics.taskTopic(agent), run.getId().toString(), taskEvent, Map.of("event-id", taskEvent.eventId().toString()));
        rememberPending(run.getId(), task.getId());
    }

    private void publishCompleted(ReviewRunEntity run, RunStatus status, List<String> unfinished) {
        outbox.enqueue(KafkaTopics.REVIEW_COMPLETED, run.getId().toString(),
                new ReviewCompletedEvent(UUID.randomUUID(), run.getId(), status.name(), unfinished, Instant.now()),
                Map.of());
    }

    private void fail(UUID runId, Exception ex) {
        runs.findById(runId).ifPresent(run -> {
            run.setStatus(RunStatus.FAILED);
            run.setError(ex.getMessage());
            run.setUpdatedAt(Instant.now());
            run.setCompletedAt(Instant.now());
        });
    }

    private String loadDiff(PrReceivedEvent event) {
        String diff = github.getDiff(event.repo(), event.prNumber());
        if (!event.headSha().equals(github.getHeadSha(event.repo(), event.prNumber()))) {
            throw new IllegalStateException("Pull request head changed while fetching the diff");
        }
        return diff;
    }

    private void rememberPending(UUID runId, UUID taskId) {
        if (!properties.getRedis().isEnabled()) {
            return;
        }
        StringRedisTemplate template = redis.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            template.opsForSet().add("run:" + runId + ":pending", taskId.toString());
        } catch (RuntimeException ignored) {
            // The database task rows are the barrier.
        }
    }
}
