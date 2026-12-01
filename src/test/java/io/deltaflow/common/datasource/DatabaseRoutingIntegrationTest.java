package io.deltaflow.common.datasource;

import io.deltaflow.dashboard.dto.SagaGraphDto;
import io.deltaflow.dashboard.service.DashboardService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies intelligent PostgreSQL read/write split routing against independent
 * Primary and Read-Replica Testcontainers, including JPA @Transactional(readOnly = true),
 * read-your-writes Primary override, and automatic Primary failover when replica fails.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DatabaseRoutingIntegrationTest {

    static final PostgreSQLContainer<?> primaryPostgres;
    static final PostgreSQLContainer<?> replicaPostgres;
    static final GenericContainer<?> redis;

    static {
        System.setProperty("api.version", "1.44");
        System.setProperty("docker.api.version", "1.44");
        System.setProperty("docker.io.api.version", "1.44");
        System.setProperty("DOCKER_API_VERSION", "1.44");

        primaryPostgres = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("deltaflow_primary")
                .withUsername("test")
                .withPassword("test");
        primaryPostgres.start();

        replicaPostgres = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("deltaflow_replica")
                .withUsername("test")
                .withPassword("test");
        replicaPostgres.start();

        redis = new GenericContainer<>("redis:7-alpine")
                .withExposedPorts(6379);
        redis.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", primaryPostgres::getJdbcUrl);
        registry.add("spring.datasource.username", primaryPostgres::getUsername);
        registry.add("spring.datasource.password", primaryPostgres::getPassword);

        registry.add("deltaflow.datasource.routing.enabled", () -> "true");
        registry.add("deltaflow.datasource.routing.replica-failure-cooldown-ms", () -> "2000");
        registry.add("deltaflow.datasource.primary.url", primaryPostgres::getJdbcUrl);
        registry.add("deltaflow.datasource.primary.username", primaryPostgres::getUsername);
        registry.add("deltaflow.datasource.primary.password", primaryPostgres::getPassword);

        registry.add("deltaflow.datasource.replicas[0].url", replicaPostgres::getJdbcUrl);
        registry.add("deltaflow.datasource.replicas[0].username", replicaPostgres::getUsername);
        registry.add("deltaflow.datasource.replicas[0].password", replicaPostgres::getPassword);
        registry.add("deltaflow.datasource.replicas[0].connection-timeout", () -> "1500");

        registry.add("deltaflow.redis.address", () -> "redis://" + redis.getHost() + ":" + redis.getFirstMappedPort());
    }

    @TestConfiguration
    static class ProbeConfig {
        @Bean
        RoutingProbeService routingProbeService(JdbcTemplate jdbcTemplate) {
            return new RoutingProbeService(jdbcTemplate);
        }
    }

    static class RoutingProbeService {
        private final JdbcTemplate jdbcTemplate;

        RoutingProbeService(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @Transactional
        public String queryDatabaseOnWriteTransaction() {
            return jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        }

        @Transactional(readOnly = true)
        public String queryDatabaseOnReadOnlyTransaction() {
            return jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        }

        @Transactional
        public void insertSagaOnPrimary(UUID sagaId, String key) {
            jdbcTemplate.update(
                    "INSERT INTO saga_instances (saga_id, tenant_id, idempotency_key, saga_type, status, current_step, payload) " +
                    "VALUES (?, 'tenant-primary', ?, 'TRANSFER', 'COMPLETED', 3, '{\"source\":\"primary\"}'::jsonb)",
                    sagaId, key
            );
        }
    }

    @Autowired
    private RoutingProbeService probeService;

    @Autowired
    private DashboardService dashboardService;

    private static final UUID PRIMARY_ONLY_SAGA_ID = UUID.randomUUID();
    private static final UUID REPLICA_ONLY_SAGA_ID = UUID.randomUUID();

    @BeforeAll
    static void migrateReplicaAndSeedMarkerData() throws Exception {
        // Primary DB is migrated automatically by Spring Boot Flyway; migrate Replica separately to host read-only dataset
        Flyway.configure()
                .dataSource(replicaPostgres.getJdbcUrl(), replicaPostgres.getUsername(), replicaPostgres.getPassword())
                .load()
                .migrate();

        try (Connection conn = DriverManager.getConnection(
                replicaPostgres.getJdbcUrl(),
                replicaPostgres.getUsername(),
                replicaPostgres.getPassword());
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO saga_instances (saga_id, tenant_id, idempotency_key, saga_type, status, current_step, payload) " +
                     "VALUES (?, 'tenant-replica', ?, 'TRANSFER', 'COMPLETED', 3, '{\"source\":\"replica\"}'::jsonb)")) {
            ps.setObject(1, REPLICA_ONLY_SAGA_ID);
            ps.setString(2, "replica-key-" + REPLICA_ONLY_SAGA_ID);
            ps.executeUpdate();
        }
    }

    @Test
    @Order(1)
    void shouldRouteWritesToPrimaryAndReadOnlyTransactionsToReplica() {
        String writeDb = probeService.queryDatabaseOnWriteTransaction();
        String readDb = probeService.queryDatabaseOnReadOnlyTransaction();

        assertThat(writeDb).isEqualTo("deltaflow_primary");
        assertThat(readDb).isEqualTo("deltaflow_replica");

        // Write a saga strictly to Primary and verify JPA @Transactional(readOnly = true) reads from Replica
        probeService.insertSagaOnPrimary(PRIMARY_ONLY_SAGA_ID, "primary-key-" + PRIMARY_ONLY_SAGA_ID);

        Optional<SagaGraphDto> replicaGraph = dashboardService.getSagaGraph(REPLICA_ONLY_SAGA_ID);
        assertThat(replicaGraph).isPresent();
        assertThat(replicaGraph.get().tenantId()).isEqualTo("tenant-replica");

        // Primary-only saga is NOT replicated to independent container, confirming @Transactional(readOnly = true) hit Replica
        Optional<SagaGraphDto> primaryNotOnReplica = dashboardService.getSagaGraph(PRIMARY_ONLY_SAGA_ID);
        assertThat(primaryNotOnReplica).isEmpty();
    }

    @Test
    @Order(2)
    void shouldHonorExplicitPrimaryOverrideForReadYourWrites() {
        DatabaseRoutingContext.forcePrimary();
        try {
            String forcedDb = probeService.queryDatabaseOnReadOnlyTransaction();
            assertThat(forcedDb).isEqualTo("deltaflow_primary");

            Optional<SagaGraphDto> primaryGraph = dashboardService.getSagaGraph(PRIMARY_ONLY_SAGA_ID);
            assertThat(primaryGraph).isPresent();
            assertThat(primaryGraph.get().tenantId()).isEqualTo("tenant-primary");
        } finally {
            DatabaseRoutingContext.clear();
        }

        // Verify ThreadLocal context was cleaned up and read-only routes back to replica
        assertThat(probeService.queryDatabaseOnReadOnlyTransaction()).isEqualTo("deltaflow_replica");
    }

    @Test
    @Order(3)
    void shouldFailOverReadOnlyQueriesToPrimaryWhenReplicaIsUnavailable() {
        // Simulate total read-replica outage
        replicaPostgres.stop();

        String failoverDb = probeService.queryDatabaseOnReadOnlyTransaction();
        assertThat(failoverDb).isEqualTo("deltaflow_primary");

        Optional<SagaGraphDto> failoverGraph = dashboardService.getSagaGraph(PRIMARY_ONLY_SAGA_ID);
        assertThat(failoverGraph).isPresent();
        assertThat(failoverGraph.get().tenantId()).isEqualTo("tenant-primary");
    }
}
