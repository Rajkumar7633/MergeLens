package com.reviewbot.common.model;

public enum AgentType {
    SECURITY,
    PERFORMANCE,
    DESIGN,
    TEST,
    VERIFIER;

    public String wireName() {
        return name().toLowerCase();
    }

    public static AgentType fromWire(String value) {
        return AgentType.valueOf(value.trim().toUpperCase());
    }
}
