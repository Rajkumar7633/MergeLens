package com.reviewbot.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.OptionalLong;

public final class FixtureGithubClient implements GithubClient {
    private final Path root;
    private final ObjectMapper mapper = new ObjectMapper();

    public FixtureGithubClient(Path root) {
        this.root = root;
    }

    @Override
    public synchronized OptionalLong findReview(String repo, long prNumber, String commitId, String marker) {
        for (JsonNode review : readPosts()) {
            if (repo.equals(review.path("repo").asText()) && prNumber == review.path("prNumber").asLong()
                    && commitId.equals(review.path("commitId").asText())
                    && review.path("body").asText().stripTrailing().endsWith(marker)) {
                return OptionalLong.of(review.path("id").asLong());
            }
        }
        return OptionalLong.empty();
    }

    @Override
    public String getHeadSha(String repo, long prNumber) {
        String sha = entry(repo, prNumber).path("headSha").asText("");
        if (sha.isBlank()) {
            throw new GithubException(502, "Fixture pull request is missing the head SHA");
        }
        return sha;
    }

    @Override
    public String getDiff(String repo, long prNumber) {
        JsonNode entry = entry(repo, prNumber);
        String diffFile = entry.path("diffFile").asText("");
        if (diffFile.isBlank()) {
            throw new GithubNotFoundException(repo + "#" + prNumber);
        }
        return read(root.resolve(diffFile));
    }

    @Override
    public String getFile(String repo, String sha, String path) {
        JsonNode files = catalog().path("files");
        String relative = files.path(path).asText("");
        if (relative.isBlank()) {
            throw new GithubNotFoundException(path);
        }
        return read(root.resolve(relative));
    }

    @Override
    public long createReview(String repo, long prNumber, String commitId, String body, List<ReviewComment> comments) {
        String key = sha(repo + "|" + prNumber + "|" + commitId + "|" + body);
        synchronized (this) {
            ArrayNode posts = readPosts();
            for (JsonNode post : posts) {
                if (key.equals(post.path("key").asText())) {
                    return post.path("id").asLong();
                }
            }
            long id = 1_000 + (posts.size() + 1);
            ObjectNode node = mapper.createObjectNode();
            node.put("key", key);
            node.put("id", id);
            node.put("repo", repo);
            node.put("prNumber", prNumber);
            node.put("commitId", commitId);
            node.put("body", body);
            node.put("comments", comments.size());
            posts.add(node);
            writePosts(posts);
            return id;
        }
    }

    @Override
    public void createStatus(String repo, String sha, String state, String description, String context) {
        synchronized (this) {
            ArrayNode posts = readPosts();
            ObjectNode node = mapper.createObjectNode();
            node.put("kind", "status");
            node.put("repo", repo);
            node.put("sha", sha);
            node.put("state", state);
            node.put("description", description);
            node.put("context", context);
            posts.add(node);
            writePosts(posts);
        }
    }

    private JsonNode entry(String repo, long prNumber) {
        JsonNode entry = catalog().path("repos").path(repo).path(Long.toString(prNumber));
        if (entry.isMissingNode() || entry.isNull()) {
            throw new GithubNotFoundException(repo + "#" + prNumber);
        }
        return entry;
    }

    private JsonNode catalog() {
        try {
            return mapper.readTree(read(root.resolve("catalog.json")));
        } catch (IOException ex) {
            throw new GithubException(500, "Could not read fixture catalog");
        }
    }

    private ArrayNode readPosts() {
        Path file = root.resolve("posted.json");
        if (!Files.exists(file)) {
            return mapper.createArrayNode();
        }
        try {
            JsonNode node = mapper.readTree(Files.readString(file));
            return node.isArray() ? (ArrayNode) node : mapper.createArrayNode();
        } catch (IOException ex) {
            return mapper.createArrayNode();
        }
    }

    private void writePosts(ArrayNode posts) {
        try {
            Files.createDirectories(root);
            Files.writeString(root.resolve("posted.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(posts));
        } catch (IOException ex) {
            throw new GithubException(500, "Could not record fixture GitHub post");
        }
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new GithubNotFoundException(path.toString());
        }
    }

    private static String sha(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
