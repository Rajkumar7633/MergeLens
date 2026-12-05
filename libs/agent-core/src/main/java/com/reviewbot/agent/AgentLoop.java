package com.reviewbot.agent;

import com.reviewbot.common.json.Jsons;

import java.util.ArrayList;

public final class AgentLoop {
    private final LlmClient llm;
    private final ToolExecutor tools;
    private final Budget budget;
    private final CheckpointSink sink;

    public AgentLoop(LlmClient llm, ToolExecutor tools, Budget budget, CheckpointSink sink) {
        this.llm = llm;
        this.tools = tools;
        this.budget = budget;
        this.sink = sink == null ? CheckpointSink.NONE : sink;
    }

    public LoopState run(LoopState state, String system, String taskPrompt) {
        int parseFailures = 0;
        while (state.getStep() < budget.maxSteps()
                && state.getTokens() < budget.maxTokens()
                && !state.isFinished()) {
            String user = taskPrompt + "\n\nTRANSCRIPT:\n" + state.renderTranscript();
            LlmResult result;
            try {
                result = llm.complete(new LlmRequest(system, user));
            } catch (RuntimeException ex) {
                state.getTranscript().add("OBSERVATION: llm failed: " + ex.getClass().getSimpleName());
                state.setStep(state.getStep() + 1);
                sink.save(state);
                break;
            }
            state.setTokens(state.getTokens() + result.totalTokens());
            state.setReducedConfidence(state.isReducedConfidence() || result.reducedConfidence());
            state.setStep(state.getStep() + 1);
            AgentAction action;
            try {
                action = AgentActionParser.parse(result.text());
                parseFailures = 0;
            } catch (IllegalArgumentException ex) {
                parseFailures++;
                state.getTranscript().add("OBSERVATION: malformed model output");
                sink.save(state);
                if (parseFailures >= 2) {
                    break;
                }
                continue;
            }
            if (action instanceof AgentAction.Finish finish) {
                state.setFindings(finish.findings().stream().filter(FindingDraft::hasEvidence).toList());
                state.setFinished(true);
                sink.save(state);
                return state;
            }
            AgentAction.ToolCall call = (AgentAction.ToolCall) action;
            if (PromptGuard.isForbidden(call.name())) {
                state.getTranscript().add("OBSERVATION: rejected tool " + call.name() + "; agents cannot post or approve");
                sink.save(state);
                continue;
            }
            String key = call.idempotencyKey();
            if (state.getObservations().containsKey(key)) {
                state.getTranscript().add("OBSERVATION: " + state.getObservations().get(key));
                sink.save(state);
                continue;
            }
            ToolResult toolResult = tools.execute(new ToolRequest(call.name(), call.arguments(), key));
            state.getObservations().put(key, toolResult.observation());
            state.getTranscript().add("TOOL " + call.name() + " " + Jsons.write(call.arguments()));
            state.getTranscript().add("OBSERVATION: " + toolResult.observation());
            sink.save(state);
        }
        if (!state.isFinished()) {
            state.setExhausted(true);
            sink.save(state);
        }
        if (state.getFindings() == null) {
            state.setFindings(new ArrayList<>());
        }
        return state;
    }
}
