package com.reviewbot.agent;

import java.util.Map;

public record ToolRequest(String name, Map<String, Object> arguments, String idempotencyKey) {
}
