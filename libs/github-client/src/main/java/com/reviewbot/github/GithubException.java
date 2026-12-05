package com.reviewbot.github;

public class GithubException extends RuntimeException {
    private final int status;

    public GithubException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
