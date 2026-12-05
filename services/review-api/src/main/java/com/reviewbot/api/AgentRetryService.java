package com.reviewbot.api;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.event.AgentTaskEvent;
import com.reviewbot.common.event.TaskPayload;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.AgentType;
import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.model.TaskStatus;
import com.reviewbot.common.outbox.OutboxWriter;
import com.reviewbot.common.persistence.AgentTaskRepository;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
class AgentRetryService {
    private final PullRequestRepository pullRequests;
    private final ReviewDraftRepository drafts;
    private final ReviewRunRepository runs;
    private final AgentTaskRepository tasks;
    private final OutboxWriter outbox;
    private final ReviewBotProperties properties;

    AgentRetryService(PullRequestRepository pullRequests, ReviewDraftRepository drafts, ReviewRunRepository runs,
                      AgentTaskRepository tasks, OutboxWriter outbox, ReviewBotProperties properties) {
        this.pullRequests = pullRequests;
        this.drafts = drafts;
        this.runs = runs;
        this.tasks = tasks;
        this.outbox = outbox;
        this.properties = properties;
    }

    @Transactional
    public int retry(UUID draftId, String agentName, Long revision) {
        AgentType agent;
        try {
            agent = AgentType.fromWire(agentName);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown specialist");
        }
        var pr = pullRequests.findForDraftUpdate(draftId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var draft = drafts.findForDecision(draftId).orElseThrow();
        var run = runs.findForUpdate(draft.getRunId()).orElseThrow();
        if (draft.getStatus() != DraftStatus.PENDING_APPROVAL || !run.getHeadSha().equals(pr.getHeadSha())
                || (revision != null && revision != draft.getFencingToken())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only the current pending draft can be retried");
        }
        var retryable = tasks.findByRunIdAndAgentAndStatusIn(run.getId(), agent.wireName(), List.of(TaskStatus.FAILED, TaskStatus.TIMED_OUT))
                .stream().filter(task -> !"why".equals(Jsons.read(task.getPayload(), TaskPayload.class).kind())).toList();
        if (retryable.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This specialist has no failed or timed-out tasks");
        }
        Instant now = Instant.now();
        for (var task : retryable) {
            var input = Jsons.read(task.getPayload(), TaskPayload.class);
            task.setStatus(TaskStatus.PENDING);
            task.setCheckpoint(null);
            task.setStepCount(0);
            task.setAttempt(0);
            task.setLeaseOwner(null);
            task.setLeaseUntil(null);
            task.setUpdatedAt(now);
            var event = new AgentTaskEvent(UUID.randomUUID(), run.getId(), task.getId(), task.getAgent(),
                    input.repo(), input.prNumber(), input.headSha(), task.getChunkIndex(), now);
            outbox.enqueue(KafkaTopics.taskTopic(agent), run.getId().toString(), event, Map.of());
        }
        long token = run.getFencingToken() + 1;
        draft.setFencingToken(token);
        draft.setStatus(DraftStatus.RETRYING);
        draft.setUpdatedAt(now);
        run.setFencingToken(token);
        run.setStatus(agent == AgentType.VERIFIER ? RunStatus.VERIFYING : RunStatus.RUNNING);
        run.setDeadlineAt(now.plusSeconds(properties.getDeadline().getSeconds()));
        run.setDeadlineFired(false);
        run.setCompletedAt(null);
        run.setUpdatedAt(now);
        return retryable.size();
    }
}
