package com.reviewbot.common.persistence;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertTrue;

class FlywayMigrationTest {
    @Test
    void migratesCoreSchema() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.builder().start()) {
            Flyway flyway = Flyway.configure()
                    .dataSource(postgres.getPostgresDatabase())
                    .locations("classpath:db/migration")
                    .load();
            flyway.migrate();
            try (Connection connection = postgres.getPostgresDatabase().getConnection();
                 ResultSet tables = connection.getMetaData().getTables(null, "public", "%", new String[]{"TABLE"})) {
                boolean runs = false;
                boolean findings = false;
                boolean outbox = false;
                while (tables.next()) {
                    String name = tables.getString("TABLE_NAME");
                    runs |= "review_runs".equals(name);
                    findings |= "findings".equals(name);
                    outbox |= "outbox".equals(name);
                }
                assertTrue(runs && findings && outbox);
            }
        }
    }
}
