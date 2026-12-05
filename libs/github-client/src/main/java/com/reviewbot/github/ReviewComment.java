package com.reviewbot.github;

public record ReviewComment(String path, int line, String body) {
}
