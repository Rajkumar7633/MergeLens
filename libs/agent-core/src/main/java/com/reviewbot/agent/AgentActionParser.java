package com.reviewbot.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.reviewbot.common.json.Jsons;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AgentActionParser {
    private AgentActionParser() {
    }

    public static AgentAction parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("empty model output");
        }
        String json = extractJson(raw);
        JsonNode root = Jsons.read(json, JsonNode.class);
        String action = text(root, "action");
        if ("TOOL".equalsIgnoreCase(action)) {
            String name = text(root, "tool");
            if (name.isBlank()) {
                throw new IllegalArgumentException("tool name missing");
            }
            return new AgentAction.ToolCall(name, arguments(root.get("arguments")));
        }
        if ("FINISH".equalsIgnoreCase(action)) {
            return new AgentAction.Finish(findings(root.get("findings")));
        }
        throw new IllegalArgumentException("unknown action " + action);
    }

    private static List<FindingDraft> findings(JsonNode node) {
        List<FindingDraft> findings = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return findings;
        }
        for (JsonNode item : node) {
            findings.add(new FindingDraft(
                    text(item, "file"),
                    intOrNull(item, "lineStart"),
                    intOrNull(item, "lineEnd"),
                    text(item, "severity").toUpperCase(Locale.ROOT),
                    text(item, "category"),
                    text(item, "message"),
                    item.path("confidence").asDouble(0),
                    evidence(item.get("evidence"))
            ));
        }
        return findings;
    }

    private static List<EvidenceDraft> evidence(JsonNode node) {
        List<EvidenceDraft> evidence = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return evidence;
        }
        for (JsonNode item : node) {
            evidence.add(new EvidenceDraft(
                    text(item, "kind"),
                    text(item, "snippet"),
                    text(item, "file"),
                    intOrNull(item, "lineStart"),
                    intOrNull(item, "lineEnd")
            ));
        }
        return evidence;
    }

    private static Map<String, Object> arguments(JsonNode node) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return arguments;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            arguments.put(field.getKey(), Jsons.mapper().convertValue(field.getValue(), Object.class));
        }
        return arguments;
    }

    private static String extractJson(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int start = trimmed.indexOf('\n');
            int end = trimmed.lastIndexOf("```");
            if (start >= 0 && end > start) {
                trimmed = trimmed.substring(start, end).trim();
            }
        }
        int open = trimmed.indexOf('{');
        int close = trimmed.lastIndexOf('}');
        if (open < 0 || close <= open) {
            throw new IllegalArgumentException("model output did not contain a JSON object");
        }
        return trimmed.substring(open, close + 1);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }

    private static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.canConvertToInt()) {
            return null;
        }
        return value.asInt();
    }
}
