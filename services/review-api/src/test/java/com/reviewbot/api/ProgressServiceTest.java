package com.reviewbot.api;

import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.model.TaskStatus;
import com.reviewbot.common.persistence.AgentTaskEntity;
import com.reviewbot.common.persistence.AgentTaskRepository;
import com.reviewbot.common.persistence.PullRequestEntity;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunEntity;
import com.reviewbot.common.persistence.ReviewRunRepository;
import com.reviewbot.common.persistence.ToolCallEntity;
import com.reviewbot.common.persistence.ToolCallRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProgressServiceTest {
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final AgentTaskRepository tasks = mock(AgentTaskRepository.class);
    private final ToolCallRepository toolCalls = mock(ToolCallRepository.class);
    private final ReviewDraftRepository drafts = mock(ReviewDraftRepository.class);
    private final ProgressService service = new ProgressService(runs, pullRequests, tasks, toolCalls, drafts);

    @Test
    void snapshotNamesTheAgentBehindEachToolCallAndHidesTheDiff() {
        UUID runId = UUID.randomUUID();
        ReviewRunEntity run = run(runId, RunStatus.RUNNING);
        AgentTaskEntity task = new AgentTaskEntity();
        task.setId(UUID.randomUUID());
        task.setRunId(runId);
        task.setAgent("test");
        task.setChunkIndex(0);
        task.setStatus(TaskStatus.RUNNING);
        task.setStepCount(2);
        task.setPayload("{\"patch\":\"SECRET DIFF CONTENT\"}");
        ToolCallEntity call = new ToolCallEntity();
        call.setTaskId(task.getId());
        call.setToolName("run_tests");
        call.setSideEffect(true);
        call.setResult("x".repeat(500));
        call.setCreatedAt(Instant.now());
        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(tasks.findByRunId(runId)).thenReturn(List.of(task));
        when(toolCalls.findByRunIdOrderByCreatedAtAsc(runId)).thenReturn(List.of(call));
        when(drafts.findByRunId(runId)).thenReturn(Optional.empty());

        ProgressService.RunProgress progress = service.snapshot(runId).orElseThrow();

        assertEquals("acme/review-bot-demo", progress.run().repo());
        assertEquals("test", progress.tools().getFirst().agent());
        assertTrue(progress.tools().getFirst().sideEffect());
        assertEquals(ProgressService.RESULT_PREVIEW_CHARS + 3, progress.tools().getFirst().resultPreview().length());
        assertFalse(progress.toString().contains("SECRET DIFF CONTENT"));
        assertFalse(progress.finished());
    }

    @Test
    void streamFinishesOnceADraftIsWaitingForAHuman() {
        UUID runId = UUID.randomUUID();
        ReviewRunEntity run = run(runId, RunStatus.PENDING_APPROVAL);
        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(tasks.findByRunId(runId)).thenReturn(List.of());
        when(toolCalls.findByRunIdOrderByCreatedAtAsc(runId)).thenReturn(List.of());
        when(drafts.findByRunId(runId)).thenReturn(Optional.empty());
        assertTrue(service.snapshot(runId).orElseThrow().finished());
        assertTrue(service.snapshot(UUID.randomUUID()).isEmpty());
    }

    private ReviewRunEntity run(UUID runId, RunStatus status) {
        PullRequestEntity pr = new PullRequestEntity();
        pr.setId(UUID.randomUUID());
        pr.setRepo("acme/review-bot-demo");
        pr.setPrNumber(12);
        pr.setTitle("Add item search");
        when(pullRequests.findById(pr.getId())).thenReturn(Optional.of(pr));
        ReviewRunEntity run = new ReviewRunEntity();
        run.setId(runId);
        run.setPrId(pr.getId());
        run.setHeadSha("abc");
        run.setStatus(status);
        run.setStartedAt(Instant.now());
        return run;
    }
}
