package com.reviewbot.orchestrator;

import com.reviewbot.common.event.AgentResultEvent;
import com.reviewbot.common.event.DeadlineFiredEvent;
import com.reviewbot.common.event.PrReceivedEvent;
import com.reviewbot.common.event.ReviewCommandEvent;
import com.reviewbot.common.event.ReviewCompletedEvent;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class OrchestratorListeners {
    private final RunService runs;

    public OrchestratorListeners(RunService runs) {
        this.runs = runs;
    }

    @KafkaListener(topics = KafkaTopics.PR_EVENTS, groupId = "orchestrator-pr")
    public void onPr(String payload) {
        runs.onPullRequest(Jsons.read(payload, PrReceivedEvent.class));
    }

    @KafkaListener(topics = KafkaTopics.AGENT_RESULTS, groupId = "orchestrator-results")
    public void onResult(String payload) {
        runs.onResult(Jsons.read(payload, AgentResultEvent.class));
    }

    @KafkaListener(topics = KafkaTopics.VERIFIED_FINDINGS, groupId = "orchestrator-verified")
    public void onVerified(String payload) {
        runs.onResult(Jsons.read(payload, AgentResultEvent.class));
    }

    @KafkaListener(topics = KafkaTopics.REVIEW_COMPLETED, groupId = "orchestrator-completed")
    public void onCompleted(String payload) {
        runs.onCompleted(Jsons.read(payload, ReviewCompletedEvent.class));
    }

    @KafkaListener(topics = KafkaTopics.REVIEW_DEADLINES, groupId = "orchestrator-deadlines")
    public void onDeadline(String payload) {
        runs.onDeadline(Jsons.read(payload, DeadlineFiredEvent.class));
    }

    @KafkaListener(topics = KafkaTopics.REVIEW_COMMANDS, groupId = "orchestrator-commands")
    public void onCommand(String payload) {
        runs.onCommand(Jsons.read(payload, ReviewCommandEvent.class));
    }
}
