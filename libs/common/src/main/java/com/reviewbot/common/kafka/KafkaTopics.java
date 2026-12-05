package com.reviewbot.common.kafka;

import com.reviewbot.common.model.AgentType;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

import java.util.ArrayList;
import java.util.List;

public final class KafkaTopics {
    public static final String PR_EVENTS = "pr.events";
    public static final String REVIEW_COMMANDS = "review.commands";
    public static final String REVIEW_PLAN = "review.plan";
    public static final String TASK_SECURITY = "review.tasks.security";
    public static final String TASK_PERFORMANCE = "review.tasks.performance";
    public static final String TASK_DESIGN = "review.tasks.design";
    public static final String TASK_TEST = "review.tasks.test";
    public static final String TASK_VERIFIER = "review.tasks.verifier";
    public static final String AGENT_RESULTS = "agent.results";
    public static final String VERIFIED_FINDINGS = "verified.findings";
    public static final String REVIEW_COMPLETED = "review.completed";
    public static final String REVIEW_DEADLINES = "review.deadlines";
    public static final String REVIEW_DECISIONS = "review.decisions";

    private static final String RETENTION_MS = "604800000";

    private KafkaTopics() {
    }

    public static String taskTopic(AgentType type) {
        return switch (type) {
            case SECURITY -> TASK_SECURITY;
            case PERFORMANCE -> TASK_PERFORMANCE;
            case DESIGN -> TASK_DESIGN;
            case TEST -> TASK_TEST;
            case VERIFIER -> TASK_VERIFIER;
        };
    }

    public static String dlq(String topic) {
        return topic + ".dlq";
    }

    public static String prKey(String repo, long prNumber) {
        return repo + "#" + prNumber;
    }

    public static List<Spec> specs() {
        List<Spec> specs = new ArrayList<>();
        specs.add(new Spec(PR_EVENTS, 6));
        specs.add(new Spec(REVIEW_COMMANDS, 3));
        specs.add(new Spec(REVIEW_PLAN, 6));
        specs.add(new Spec(TASK_SECURITY, 6));
        specs.add(new Spec(TASK_PERFORMANCE, 6));
        specs.add(new Spec(TASK_DESIGN, 6));
        specs.add(new Spec(TASK_TEST, 3));
        specs.add(new Spec(TASK_VERIFIER, 3));
        specs.add(new Spec(AGENT_RESULTS, 6));
        specs.add(new Spec(VERIFIED_FINDINGS, 6));
        specs.add(new Spec(REVIEW_COMPLETED, 6));
        specs.add(new Spec(REVIEW_DEADLINES, 3));
        specs.add(new Spec(REVIEW_DECISIONS, 3));
        List<Spec> withDlq = new ArrayList<>(specs);
        for (Spec spec : specs) {
            withDlq.add(new Spec(dlq(spec.name()), spec.partitions()));
        }
        return List.copyOf(withDlq);
    }

    public static KafkaAdmin.NewTopics declaredTopics() {
        var topics = specs().stream()
                .map(spec -> TopicBuilder.name(spec.name())
                        .partitions(spec.partitions())
                        .replicas(1)
                        .config(TopicConfig.RETENTION_MS_CONFIG, RETENTION_MS)
                        .build())
                .toArray(org.apache.kafka.clients.admin.NewTopic[]::new);
        return new KafkaAdmin.NewTopics(topics);
    }

    public record Spec(String name, int partitions) {
    }
}
