package com.reviewbot.api;

import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.persistence.AgentTaskEntity;
import com.reviewbot.common.persistence.AgentTaskRepository;
import com.reviewbot.common.persistence.PullRequestEntity;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunEntity;
import com.reviewbot.common.persistence.ReviewRunRepository;
import com.reviewbot.common.persistence.ToolCallEntity;
import com.reviewbot.common.persistence.ToolCallRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class ProgressService {
    static final int RESULT_PREVIEW_CHARS = 160;
    private static final Set<RunStatus> TERMINAL = EnumSet.of(
            RunStatus.PENDING_APPROVAL, RunStatus.APPROVED, RunStatus.POSTED, RunStatus.FAILED, RunStatus.DISMISSED,
            RunStatus.SUPERSEDED, RunStatus.FINALIZED);

    private final ReviewRunRepository runs;
    private final PullRequestRepository pullRequests;
    private final AgentTaskRepository tasks;
    private final ToolCallRepository toolCalls;
    private final ReviewDraftRepository drafts;

    public ProgressService(ReviewRunRepository runs, PullRequestRepository pullRequests, AgentTaskRepository tasks,
                           ToolCallRepository toolCalls, ReviewDraftRepository drafts) {
        this.runs = runs;
        this.pullRequests = pullRequests;
        this.tasks = tasks;
        this.toolCalls = toolCalls;
        this.drafts = drafts;
    }

    public List<RunSummary> recent() {
        return runs.findTop20ByOrderByStartedAtDesc().stream().map(this::summary).toList();
    }

    public Optional<RunProgress> snapshot(UUID runId) {
        return runs.findById(runId).map(run -> {
            List<AgentTaskEntity> runTasks = tasks.findByRunId(runId).stream()
                    .sorted(Comparator.comparing(AgentTaskEntity::getAgent).thenComparingInt(AgentTaskEntity::getChunkIndex))
                    .toList();
            Map<UUID, String> agentByTask = new HashMap<>();
            runTasks.forEach(task -> agentByTask.put(task.getId(), task.getAgent()));
            List<TaskView> taskViews = runTasks.stream()
                    .map(task -> new TaskView(task.getAgent(), task.getChunkIndex(), task.getStatus().name(), task.getStepCount()))
                    .toList();
            List<ToolView> toolViews = toolCalls.findByRunIdOrderByCreatedAtAsc(runId).stream()
                    .map(call -> tool(call, agentByTask.getOrDefault(call.getTaskId(), "unknown")))
                    .toList();
            String draftId = drafts.findByRunId(runId).map(draft -> draft.getId().toString()).orElse(null);
            return new RunProgress(summary(run), taskViews, toolViews, draftId, TERMINAL.contains(run.getStatus()));
        });
    }

    private RunSummary summary(ReviewRunEntity run) {
        PullRequestEntity pr = pullRequests.findById(run.getPrId()).orElse(null);
        return new RunSummary(run.getId().toString(),
                pr == null ? "unknown" : pr.getRepo(),
                pr == null ? 0 : pr.getPrNumber(),
                pr == null ? "" : pr.getTitle(),
                run.getHeadSha(),
                run.getStatus().name(),
                run.getTokensUsed(),
                run.isReducedConfidence(),
                run.getUnfinishedAgents(),
                run.getStartedAt(),
                run.getCompletedAt(),
                pr == null ? null : pr.getHeadBranch());
    }

    private static ToolView tool(ToolCallEntity call, String agent) {
        String result = call.getResult() == null ? "" : call.getResult();
        String preview = result.length() > RESULT_PREVIEW_CHARS ? result.substring(0, RESULT_PREVIEW_CHARS) + "..." : result;
        return new ToolView(agent, call.getToolName(), call.isSideEffect(), preview, call.getCreatedAt());
    }

    public record RunSummary(String runId, String repo, long prNumber, String title, String headSha, String status,
                             long tokensUsed, boolean reducedConfidence, String unfinishedAgents,
                             Instant startedAt, Instant completedAt, String branch) {
    }

    public record TaskView(String agent, int chunkIndex, String status, int steps) {
    }

    public record ToolView(String agent, String tool, boolean sideEffect, String resultPreview, Instant at) {
    }

    public record RunProgress(RunSummary run, List<TaskView> tasks, List<ToolView> tools, String draftId, boolean finished) {
    }
}
