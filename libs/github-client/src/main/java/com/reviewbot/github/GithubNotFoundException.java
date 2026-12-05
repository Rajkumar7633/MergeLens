package com.reviewbot.github;

public class GithubNotFoundException extends GithubException {
    public GithubNotFoundException(String path) {
        super(404, "GitHub resource not found: " + path);
    }
}
