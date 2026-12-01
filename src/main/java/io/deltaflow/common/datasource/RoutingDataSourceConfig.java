package io.deltaflow.common.datasource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

/**
 * Configures the primary HikariCP DataSource, optional read-replica HikariCP pools,
 * {@link ReplicationRoutingDataSource}, and {@link LazyConnectionDataSourceProxy}.
 */
@Configuration
@EnableConfigurationProperties(DatabaseRoutingProperties.class)
@ConditionalOnProperty(name = "deltaflow.datasource.routing.enabled", havingValue = "true", matchIfMissing = true)
public class RoutingDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(RoutingDataSourceConfig.class);
    private static final long DEFAULT_PRIMARY_CONNECTION_TIMEOUT_MS = 20000L;
    private static final long DEFAULT_REPLICA_CONNECTION_TIMEOUT_MS = 3000L;

    private final List<HikariDataSource> managedPools = new ArrayList<>();

    @Bean
    @Primary
    public DataSource dataSource(DatabaseRoutingProperties properties, Environment env) {
        HikariDataSource primaryPool = buildPrimaryPool(properties.getPrimary(), env);
        managedPools.add(primaryPool);

        List<DataSource> replicaPools = new ArrayList<>();
        List<DatabaseRoutingProperties.PoolConfig> replicaConfigs = properties.getReplicas();
        for (int i = 0; i < replicaConfigs.size(); i++) {
            DatabaseRoutingProperties.PoolConfig replicaCfg = replicaConfigs.get(i);
            if (replicaCfg.getUrl() != null && !replicaCfg.getUrl().isBlank()) {
                HikariDataSource replicaPool = buildReplicaPool(replicaCfg, properties.getPrimary(), env, i);
                managedPools.add(replicaPool);
                replicaPools.add(replicaPool);
            }
        }

        log.info("Initialized DeltaFlow ReplicationRoutingDataSource: primary=[{}], replicas=[{}]",
                primaryPool.getJdbcUrl(), replicaPools.size());

        ReplicationRoutingDataSource routingDataSource = new ReplicationRoutingDataSource(
                primaryPool,
                replicaPools,
                properties.getRouting().getReplicaFailureCooldownMs()
        );
        routingDataSource.afterPropertiesSet();

        // Defer physical connection checkout until first statement execution so @Transactional(readOnly = true) is active
        return new LazyConnectionDataSourceProxy(routingDataSource);
    }

    @PreDestroy
    public void shutdownPools() {
        for (HikariDataSource pool : managedPools) {
            if (!pool.isClosed()) {
                pool.close();
            }
        }
    }

    private HikariDataSource buildPrimaryPool(DatabaseRoutingProperties.PoolConfig primaryCfg, Environment env) {
        String url = resolveNonBlank(primaryCfg.getUrl(), env.getProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/deltaflow"));
        String username = resolveNonBlank(primaryCfg.getUsername(), env.getProperty("spring.datasource.username", "postgres"));
        String password = resolvePassword(primaryCfg.getPassword(), env.getProperty("spring.datasource.password", "postgres"));
        String driver = resolveNonBlank(primaryCfg.getDriverClassName(), env.getProperty("spring.datasource.driver-class-name", "org.postgresql.Driver"));

        HikariConfig config = new HikariConfig();
        config.setPoolName("DeltaFlow-Primary-Pool");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setDriverClassName(driver);
        config.setMaximumPoolSize(primaryCfg.getMaximumPoolSize());
        config.setMinimumIdle(primaryCfg.getMinimumIdle());
        config.setIdleTimeout(primaryCfg.getIdleTimeout());
        config.setConnectionTimeout(primaryCfg.getConnectionTimeout() != null
                ? primaryCfg.getConnectionTimeout()
                : DEFAULT_PRIMARY_CONNECTION_TIMEOUT_MS);

        return new HikariDataSource(config);
    }

    private HikariDataSource buildReplicaPool(
            DatabaseRoutingProperties.PoolConfig replicaCfg,
            DatabaseRoutingProperties.PoolConfig primaryFallback,
            Environment env,
            int index
    ) {
        String defaultUser = resolveNonBlank(primaryFallback.getUsername(), env.getProperty("spring.datasource.username", "postgres"));
        String defaultPass = resolvePassword(primaryFallback.getPassword(), env.getProperty("spring.datasource.password", "postgres"));

        String url = replicaCfg.getUrl();
        String username = resolveNonBlank(replicaCfg.getUsername(), defaultUser);
        String password = resolvePassword(replicaCfg.getPassword(), defaultPass);
        String driver = resolveNonBlank(replicaCfg.getDriverClassName(), "org.postgresql.Driver");

        HikariConfig config = new HikariConfig();
        config.setPoolName("DeltaFlow-Replica-Pool-" + index);
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setDriverClassName(driver);
        config.setMaximumPoolSize(replicaCfg.getMaximumPoolSize());
        config.setMinimumIdle(replicaCfg.getMinimumIdle());
        config.setIdleTimeout(replicaCfg.getIdleTimeout());
        config.setConnectionTimeout(replicaCfg.getConnectionTimeout() != null
                ? replicaCfg.getConnectionTimeout()
                : DEFAULT_REPLICA_CONNECTION_TIMEOUT_MS);
        // Allow startup even if replica instance is temporarily unavailable; runtime routes will fail over to Primary
        config.setInitializationFailTimeout(-1);
        config.setReadOnly(true);

        return new HikariDataSource(config);
    }

    private String resolveNonBlank(String candidate, String fallback) {
        if (candidate != null && !candidate.isBlank()) {
            return candidate;
        }
        return fallback;
    }

    private String resolvePassword(String candidate, String fallback) {
        if (candidate != null && !candidate.isEmpty()) {
            return candidate;
        }
        return fallback;
    }
}
