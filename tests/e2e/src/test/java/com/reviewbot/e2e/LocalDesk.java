package com.reviewbot.e2e;

import com.reviewbot.api.ReviewApiApplication;
import com.reviewbot.feedback.FeedbackApplication;
import com.reviewbot.gateway.WebhookGatewayApplication;
import com.reviewbot.orchestrator.OrchestratorApplication;
import com.reviewbot.poster.ReviewPosterApplication;
import com.reviewbot.worker.AgentWorkerApplication;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * Starts the review services on fixed ports against embedded PostgreSQL and Kafka so the dashboard
 * at http://localhost:5173 can be clicked through. GitHub stays in fixture mode.
 */
public class LocalDesk {
    private static final String SECRET = "dev-webhook-secret";
    private static final String HEAD = "abc123def4567890abc123def4567890abc123de";

    public static void main(String[] args) throws Exception {
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
        EmbeddedKafkaKraftBroker kafka = new EmbeddedKafkaKraftBroker(1, 3);
        kafka.brokerProperty("group.initial.rebalance.delay.ms", "0");
        kafka.brokerProperty("auto.create.topics.enable", "false");
        kafka.afterPropertiesSet();
        Path fixtures = copyFixtures();

        List<ConfigurableApplicationContext> contexts = new ArrayList<>();
        contexts.add(start(OrchestratorApplication.class, "orchestrator", null, 0, postgres, kafka, fixtures));
        for (String agent : List.of("security", "performance", "design", "test", "verifier")) {
            contexts.add(start(AgentWorkerApplication.class, "agent-" + agent, agent, 0, postgres, kafka, fixtures));
        }
        contexts.add(start(FeedbackApplication.class, "feedback", null, 0, postgres, kafka, fixtures));
        contexts.add(start(ReviewPosterApplication.class, "review-poster", null, 0, postgres, kafka, fixtures));
        contexts.add(start(ReviewApiApplication.class, "review-api", null, 8083, postgres, kafka, fixtures));
        contexts.add(start(WebhookGatewayApplication.class, "webhook-gateway", null, 8080, postgres, kafka, fixtures));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (int i = contexts.size() - 1; i >= 0; i--) {
                contexts.get(i).close();
            }
            kafka.destroy();
            try {
                postgres.close();
            } catch (Exception ignored) {
                // The process is exiting.
            }
        }));

        String delivery = java.util.UUID.randomUUID().toString();
        byte[] payload = ("""
                {"action":"opened","number":12,
                 "pull_request":{"number":12,"title":"Add item search",
                   "head":{"sha":"%s"},"base":{"sha":"0000000000000000000000000000000000000000"}},
                 "repository":{"full_name":"acme/review-bot-demo"},
                 "installation":{"id":42}}
                """).formatted(HEAD).getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> accepted = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/webhooks/github"))
                        .header("Content-Type", "application/json")
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", delivery)
                        .header("X-Hub-Signature-256", sign(payload))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        System.out.println("LOCAL DESK READY");
        System.out.println("dashboard http://localhost:5173");
        System.out.println("api       http://localhost:8083/api/drafts/pending");
        System.out.println("webhook   " + accepted.statusCode());
        Thread.currentThread().join();
    }

    private static ConfigurableApplicationContext start(Class<?> app, String name, String agentType, int port,
                                                        EmbeddedPostgres postgres, EmbeddedKafkaKraftBroker kafka,
                                                        Path fixtures) {
        List<String> arguments = new ArrayList<>(List.of(
                "--spring.config.name=local-" + name,
                "--spring.config.import=classpath:reviewbot-shared.yml",
                "--spring.application.name=" + name,
                "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres",
                "--spring.datasource.password=postgres",
                "--spring.datasource.hikari.maximum-pool-size=4",
                "--spring.kafka.bootstrap-servers=" + kafka.getBrokersAsString(),
                "--spring.kafka.consumer.group-id=" + name,
                "--spring.kafka.consumer.properties.metadata.max.age.ms=1000",
                "--spring.data.redis.host=127.0.0.1",
                "--spring.data.redis.port=1",
                "--spring.jmx.enabled=false",
                "--server.port=" + port,
                "--management.tracing.enabled=false",
                "--management.otlp.metrics.export.enabled=false",
                "--logging.level.root=WARN",
                "--logging.level.com.reviewbot=INFO",
                "--reviewbot.webhook-secret=" + SECRET,
                "--reviewbot.redis.enabled=false",
                "--reviewbot.github.mode=fixture",
                "--reviewbot.github.fixture-root=" + fixtures,
                "--reviewbot.llm.provider=heuristic",
                "--reviewbot.outbox.delay-ms=100",
                "--reviewbot.deadline.poll-ms=1000"));
        if (agentType != null) {
            arguments.add("--reviewbot.agent.type=" + agentType);
        }
        return new SpringApplicationBuilder(app).run(arguments.toArray(String[]::new));
    }

    private static Path copyFixtures() throws Exception {
        Path source = repoRoot().resolve("demo/fixtures");
        Path target = Files.createTempDirectory("reviewbot-local-fixtures");
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.toList()) {
                Path destination = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(destination);
                } else if (!file.getFileName().toString().equals("posted.json")) {
                    Files.copy(file, destination);
                }
            }
        }
        return target;
    }

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("demo/fixtures/catalog.json"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("demo/fixtures/catalog.json not found");
        }
        return dir;
    }

    private static String sign(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload));
    }
}
