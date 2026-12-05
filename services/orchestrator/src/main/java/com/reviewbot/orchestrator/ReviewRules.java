package com.reviewbot.orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.reviewbot.common.json.Jsons;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public record ReviewRules(Double minConfidence, Set<String> disabledCategories, List<String> ignorePaths, boolean autoPostLow) {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public ReviewRules {
        disabledCategories = disabledCategories == null ? Set.of() : Set.copyOf(disabledCategories);
        ignorePaths = ignorePaths == null ? List.of() : List.copyOf(ignorePaths);
    }

    public static ReviewRules defaults() {
        return new ReviewRules(null, Set.of(), List.of(), false);
    }

    public static ObjectNode parseYaml(String yaml) {
        if (yaml == null || yaml.isBlank()) {
            return MAPPER.createObjectNode();
        }
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(10);
        options.setCodePointLimit(64 * 1024);
        Object loaded = new Yaml(new SafeConstructor(options)).load(yaml);
        JsonNode node = MAPPER.valueToTree(loaded);
        if (!node.isObject()) {
            throw new IllegalArgumentException(".review.yml must be a mapping");
        }
        return (ObjectNode) node;
    }

    public static ObjectNode parseJson(String json) {
        if (json == null || json.isBlank()) {
            return MAPPER.createObjectNode();
        }
        JsonNode node = Jsons.read(json, JsonNode.class);
        return node.isObject() ? (ObjectNode) node : MAPPER.createObjectNode();
    }

    public static ReviewRules merge(ObjectNode repoFile, ObjectNode adminRules) {
        ObjectNode merged = repoFile.deepCopy();
        merged.setAll(adminRules);
        return from(merged);
    }

    public static ReviewRules from(JsonNode node) {
        Double min = node.hasNonNull("minConfidence") ? clamp(node.get("minConfidence").asDouble()) : null;
        Set<String> disabled = new LinkedHashSet<>();
        node.path("disabledCategories").forEach(item -> disabled.add(item.asText().toLowerCase(Locale.ROOT)));
        List<String> ignore = new ArrayList<>();
        node.path("ignorePaths").forEach(item -> ignore.add(item.asText()));
        return new ReviewRules(min, disabled, ignore, node.path("autoPostLow").asBoolean(false));
    }

    public String toJson() {
        return Jsons.write(this);
    }

    public static ReviewRules fromSnapshot(String json) {
        if (json == null || json.isBlank()) {
            return defaults();
        }
        return from(Jsons.read(json, JsonNode.class));
    }

    public boolean ignores(String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        return ignorePaths.stream().anyMatch(glob -> globToRegex(glob).matcher(normalized).matches());
    }

    static Pattern globToRegex(String glob) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                i++;
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') {
                    i++;
                    regex.append("(?:.*/)?");
                } else {
                    regex.append(".*");
                }
            } else if (c == '*') {
                regex.append("[^/]*");
            } else if (c == '?') {
                regex.append("[^/]");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
