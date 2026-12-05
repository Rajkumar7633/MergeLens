package com.reviewbot.agent;

import com.reviewbot.common.model.AgentType;

import java.util.List;

public interface DiffAnalyzer {
    AgentType type();

    List<FindingDraft> analyze(String diff);
}
