package com.reviewbot.github;

import java.util.List;
import java.util.OptionalLong;

public interface GithubClient {
    String getHeadSha(String repo, long prNumber);

    String getDiff(String repo, long prNumber);

    String getFile(String repo, String sha, String path);

    long createReview(String repo, long prNumber, String commitId, String body, List<ReviewComment> comments);

    OptionalLong findReview(String repo, long prNumber, String commitId, String marker);

    void createStatus(String repo, String sha, String state, String description, String context);
}
