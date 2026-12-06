package com.farmflow.schema;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
@ActiveProfiles("test")
public class SchemaMigrationGateTest {

    private static final String GATE_DATABASE = "farmflow_migration_gate";
    private static final PostgreSQLContainer<?> POSTGRES_CONTAINER;
    private static final boolean HAS_EXTERNAL_POSTGRES;
    private static final String EXTERNAL_GATE_URL;
    private static final String EXTERNAL_USERNAME;
    private static final String EXTERNAL_PASSWORD;

    static {
        String envUrl = System.getenv("SPRING_DATASOURCE_URL");
        HAS_EXTERNAL_POSTGRES = envUrl != null && envUrl.startsWith("jdbc:postgresql:");
        EXTERNAL_USERNAME = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "postgres");
        EXTERNAL_PASSWORD = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "postgres");

        if (HAS_EXTERNAL_POSTGRES) {
            POSTGRES_CONTAINER = null;
            EXTERNAL_GATE_URL = prepareIsolatedExternalDatabase(envUrl, EXTERNAL_USERNAME, EXTERNAL_PASSWORD);
        } else if (isDockerAvailable()) {
            PostgreSQLContainer<?> container = null;
            try {
                container = new PostgreSQLContainer<>("postgres:17-alpine")
                        .withDatabaseName("farmflow_gate")
                        .withUsername("postgres")
                        .withPassword("postgres");
                container.start();
            } catch (Throwable t) {
                container = null;
            }
            POSTGRES_CONTAINER = container;
            EXTERNAL_GATE_URL = null;
        } else {
            POSTGRES_CONTAINER = null;
            EXTERNAL_GATE_URL = null;
        }
    }

    private static String prepareIsolatedExternalDatabase(String envUrl, String username, String password) {
        try (Connection conn = DriverManager.getConnection(envUrl, username, password);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS " + GATE_DATABASE + " WITH (FORCE)");
            stmt.execute("CREATE DATABASE " + GATE_DATABASE);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize isolated migration gate database", e);
        }
        int queryIdx = envUrl.indexOf('?');
        String basePart = queryIdx >= 0 ? envUrl.substring(0, queryIdx) : envUrl;
        String queryPart = queryIdx >= 0 ? envUrl.substring(queryIdx) : "";
        int lastSlash = basePart.lastIndexOf('/');
        return basePart.substring(0, lastSlash + 1) + GATE_DATABASE + queryPart;
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
        if (POSTGRES_CONTAINER != null && POSTGRES_CONTAINER.isRunning()) {
            registry.add("spring.datasource.url", POSTGRES_CONTAINER::getJdbcUrl);
            registry.add("spring.datasource.username", POSTGRES_CONTAINER::getUsername);
            registry.add("spring.datasource.password", POSTGRES_CONTAINER::getPassword);
            registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
            registry.add("spring.flyway.enabled", () -> "true");
            registry.add("spring.flyway.baseline-on-migrate", () -> "false");
            registry.add("spring.flyway.user", POSTGRES_CONTAINER::getUsername);
            registry.add("spring.flyway.password", POSTGRES_CONTAINER::getPassword);
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        } else if (HAS_EXTERNAL_POSTGRES && EXTERNAL_GATE_URL != null) {
            registry.add("spring.datasource.url", () -> EXTERNAL_GATE_URL);
            registry.add("spring.datasource.username", () -> EXTERNAL_USERNAME);
            registry.add("spring.datasource.password", () -> EXTERNAL_PASSWORD);
            registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
            registry.add("spring.flyway.enabled", () -> "true");
            registry.add("spring.flyway.baseline-on-migrate", () -> "false");
            registry.add("spring.flyway.user", () -> EXTERNAL_USERNAME);
            registry.add("spring.flyway.password", () -> EXTERNAL_PASSWORD);
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        }
    }

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    @Test
    void contextLoadsWithRealMigrations() {
        boolean canRun = (POSTGRES_CONTAINER != null && POSTGRES_CONTAINER.isRunning()) || HAS_EXTERNAL_POSTGRES;
        Assumptions.assumeTrue(canRun,
                "Neither Testcontainers Docker nor external PostgreSQL is available. Skipping real PostgreSQL migration gate validation.");

        assertNotNull(jdbcTemplate, "JdbcTemplate must be present in application context");

        Integer machineryCount = jdbcTemplate.queryForObject("SELECT count(*) FROM machinery", Integer.class);
        assertNotNull(machineryCount);

        Integer inventoryCount = jdbcTemplate.queryForObject("SELECT count(*) FROM inventory_items", Integer.class);
        assertNotNull(inventoryCount);

        Integer pestRecordsCount = jdbcTemplate.queryForObject("SELECT count(*) FROM pest_scouting_records", Integer.class);
        assertNotNull(pestRecordsCount);
    }
}
