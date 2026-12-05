package com.reviewbot.common.model;

public enum Severity {
    INFO(1),
    LOW(2),
    MEDIUM(3),
    HIGH(4),
    CRITICAL(5);

    private final int weight;

    Severity(int weight) {
        this.weight = weight;
    }

    public int weight() {
        return weight;
    }

    public static Severity fromWire(String value) {
        return Severity.valueOf(value.trim().toUpperCase());
    }
}
