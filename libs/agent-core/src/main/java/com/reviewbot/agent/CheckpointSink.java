package com.reviewbot.agent;

public interface CheckpointSink {
    void save(LoopState state);

    CheckpointSink NONE = state -> {
    };
}
