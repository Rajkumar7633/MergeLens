package com.reviewbot.common.model;

public final class LocalReview {
    public static final String REPOSITORY = "Local patches";
    public static final String ACTION = "local_patch";

    private LocalReview() {
    }

    public static boolean isLocal(long number) {
        return number < 0;
    }
}
