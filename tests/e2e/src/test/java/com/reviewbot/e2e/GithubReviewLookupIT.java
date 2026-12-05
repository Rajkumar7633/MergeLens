package com.reviewbot.e2e;

import com.reviewbot.github.GithubAppAuthenticator;
import com.reviewbot.github.HttpGithubClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GithubReviewLookupIT {
    @Test
    void findsTheSubmittedReviewOnTheNextPageForTheReviewedCommit() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requested = new CopyOnWriteArrayList<String>();
        String firstPage = "[" + String.join(",", Collections.nCopies(100, "{}")) + "]";
        String secondPage = """
                [
                  {"id":20,"commit_id":"other","state":"COMMENTED","body":"<!-- marker -->"},
                  {"id":21,"commit_id":"reviewed","state":"PENDING","body":"<!-- marker -->"},
                  {"id":22,"commit_id":"reviewed","state":"COMMENTED","body":"A finding <!-- marker -->"}
                ]
                """;
        server.createContext("/repos/owner/repo/pulls/12/reviews", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            requested.add(query);
            byte[] response = (query.endsWith("page=1") ? firstPage : secondPage).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            var auth = mock(GithubAppAuthenticator.class);
            when(auth.installationToken(42)).thenReturn("test-token");
            var client = new HttpGithubClient("http://127.0.0.1:" + server.getAddress().getPort(), auth, 42);
            assertEquals(22L, client.findReview("owner/repo", 12, "reviewed", "<!-- marker -->").orElseThrow());
            assertEquals(List.of("per_page=100&page=1", "per_page=100&page=2"), requested);
        } finally {
            server.stop(0);
        }
    }
}
