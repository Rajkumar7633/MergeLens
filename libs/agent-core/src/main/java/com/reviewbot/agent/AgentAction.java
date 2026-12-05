package com.reviewbot.agent;

import com.reviewbot.common.hash.Fingerprint;
import com.reviewbot.common.json.Jsons;

import java.util.List;
import java.util.Map;

public sealed interface AgentAction permits AgentAction.ToolCall, AgentAction.Finish {
    record ToolCall(String name, Map<String, Object> arguments) implements AgentAction {
        public String idempotencyKey() {
            return name + ":" + Fingerprint.sha256(Jsons.write(arguments == null ? Map.of() : arguments));
        }
    }

    record Finish(List<FindingDraft> findings) implements AgentAction {
    }
}
