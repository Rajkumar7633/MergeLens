package com.reviewbot.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.reviewbot.common.event.PrReceivedEvent;
import com.reviewbot.common.event.ReviewCommandEvent;
import com.reviewbot.common.json.Jsons;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class GithubEventParser {
    private GithubEventParser() {
    }

    public static Optional<Object> parse(String githubEvent, byte[] body) {
        JsonNode root = Jsons.read(new String(body, java.nio.charset.StandardCharsets.UTF_8), JsonNode.class);
        if ("ping".equals(githubEvent)) {
            return Optional.empty();
        }
        if ("pull_request".equals(githubEvent)) {
            String action = text(root, "action");
            if (!action.equals("opened") && !action.equals("synchronize") && !action.equals("reopened") && !action.equals("ready_for_review")) {
                return Optional.empty();
            }
            JsonNode pr = root.path("pull_request");
            String repo = root.path("repository").path("full_name").asText("");
            long number = pr.path("number").asLong(root.path("number").asLong(0));
            String head = pr.path("head").path("sha").asText("");
            if (repo.isBlank() || number <= 0 || head.isBlank()) {
                throw new IllegalArgumentException("pull_request payload is missing repo, number, or head sha");
            }
            Long installation = root.path("installation").path("id").isNumber() ? root.path("installation").path("id").asLong() : null;
            return Optional.of(new PrReceivedEvent(
                    UUID.randomUUID(),
                    null,
                    repo,
                    number,
                    head,
                    pr.path("base").path("sha").asText(""),
                    action,
                    pr.path("title").asText(""),
                    installation,
                    Instant.now(), pr.path("head").path("ref").asText(null)));
        }
        if ("issue_comment".equals(githubEvent) && "created".equals(text(root, "action"))) {
            String bodyText = root.path("comment").path("body").asText("");
            if (!bodyText.trim().toLowerCase(Locale.ROOT).startsWith("@review-bot")) {
                return Optional.empty();
            }
            String repo = root.path("repository").path("full_name").asText("");
            long number = root.path("issue").path("number").asLong(0);
            if (repo.isBlank() || number <= 0) {
                throw new IllegalArgumentException("issue_comment payload is missing repo or number");
            }
            return Optional.of(new ReviewCommandEvent(
                    UUID.randomUUID(),
                    null,
                    repo,
                    number,
                    root.path("comment").path("id").asText(""),
                    bodyText,
                    root.path("comment").path("user").path("login").asText(""),
                    Instant.now()));
        }
        return Optional.empty();
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asText("");
    }
}
