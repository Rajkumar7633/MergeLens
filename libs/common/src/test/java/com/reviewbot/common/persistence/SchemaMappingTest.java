package com.reviewbot.common.persistence;

import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.model.Severity;
import com.reviewbot.common.model.TaskStatus;
import com.reviewbot.common.model.VerificationStatus;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Boots JPA with ddl-auto=validate against the Flyway schema, exactly as every service does at startup,
 * and round-trips the columns whose SQL type differs from Hibernate's default for a String.
 */
class SchemaMappingTest {
    @Test
    void entitiesMatchTheMigratedSchemaAndRoundTrip() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
             ConfigurableApplicationContext context = new SpringApplicationBuilder(JpaOnly.class).run(
                     "--spring.config.name=schema-mapping-test",
                     "--spring.main.web-application-type=none",
                     "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"),
                     "--spring.datasource.username=postgres",
                     "--spring.datasource.password=postgres",
                     "--spring.jpa.hibernate.ddl-auto=validate",
                     "--spring.kafka.admin.auto-create=false",
                     "--reviewbot.outbox.delay-ms=3600000",
                     "--logging.level.root=WARN")) {
            Instant now = Instant.now();
            PullRequestEntity pr = new PullRequestEntity();
            pr.setId(UUID.randomUUID());
            pr.setRepo("acme/demo");
            pr.setPrNumber(1);
            pr.setHeadSha("abc");
            pr.setStatus("OPEN");
            pr.setCreatedAt(now);
            pr.setUpdatedAt(now);
            context.getBean(PullRequestRepository.class).save(pr);

            ReviewRunEntity run = new ReviewRunEntity();
            run.setId(UUID.randomUUID());
            run.setPrId(pr.getId());
            run.setHeadSha("abc");
            run.setStatus(RunStatus.RUNNING);
            run.setRules("{\"ignorePaths\":[\"**/generated/**\"]}");
            run.setStartedAt(now);
            run.setUpdatedAt(now);
            context.getBean(ReviewRunRepository.class).save(run);

            AgentTaskEntity task = new AgentTaskEntity();
            task.setId(UUID.randomUUID());
            task.setRunId(run.getId());
            task.setAgent("test");
            task.setStatus(TaskStatus.RUNNING);
            task.setPayload("{\"kind\":\"why\"}");
            task.setCheckpoint("\"a plain answer stored as a JSON string\"");
            task.setCreatedAt(now);
            task.setUpdatedAt(now);
            context.getBean(AgentTaskRepository.class).save(task);

            ToolCallEntity call = new ToolCallEntity();
            call.setId(UUID.randomUUID());
            call.setTaskId(task.getId());
            call.setRunId(run.getId());
            call.setToolName("run_tests");
            call.setArguments("{}");
            call.setResult("kept=false sandbox=unavailable failsOnBug=false passesOnFix=false");
            call.setIdempotencyKey("step-1");
            call.setCreatedAt(now);
            context.getBean(ToolCallRepository.class).save(call);

            FindingEntity finding = new FindingEntity();
            finding.setId(UUID.randomUUID());
            finding.setRunId(run.getId());
            finding.setAgent("security");
            finding.setFile("A.java");
            finding.setSeverity(Severity.HIGH);
            finding.setCategory("sql_injection");
            finding.setMessage("m");
            finding.setConfidence(0.9);
            finding.setFingerprint("f".repeat(64));
            finding.setVerification(VerificationStatus.UNVERIFIED);
            finding.setCreatedAt(now);
            context.getBean(FindingRepository.class).save(finding);

            assertEquals(call.getResult(), context.getBean(ToolCallRepository.class).findById(call.getId()).orElseThrow().getResult());
            assertEquals(finding.getId(), context.getBean(FindingRepository.class)
                    .findByRunIdAndFingerprint(run.getId(), "f".repeat(64)).orElseThrow().getId());
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class JpaOnly {
    }
}
