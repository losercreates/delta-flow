package io.deltaflow.common.redis;

import io.deltaflow.idempotency.lock.DistributedLockManager;
import io.deltaflow.idempotency.lock.RedisDistributedLock;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.ClusterServersConfig;
import org.redisson.config.Config;
import org.redisson.config.SentinelServersConfig;
import org.redisson.config.SingleServerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.List;

/**
 * Configures the {@link RedissonClient} dynamically across STANDALONE, SENTINEL,
 * and CLUSTER topologies, preserving distributed lock lease coordination.
 */
@Configuration
@EnableConfigurationProperties(RedisProperties.class)
public class RedissonConfig {

    private static final Logger log = LoggerFactory.getLogger(RedissonConfig.class);

    private final RedisProperties redisProperties;
    private final String springDataRedisUrl;
    private final String redisHost;
    private final int redisPort;

    @Autowired
    public RedissonConfig(
            RedisProperties redisProperties,
            @Value("${spring.data.redis.url:#{null}}") String springDataRedisUrl,
            @Value("${spring.data.redis.host:localhost}") String redisHost,
            @Value("${spring.data.redis.port:6379}") int redisPort
    ) {
        this.redisProperties = redisProperties;
        this.springDataRedisUrl = springDataRedisUrl;
        this.redisHost = redisHost;
        this.redisPort = redisPort;
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(RedissonClient.class)
    public RedissonClient redissonClient() {
        Config config = buildRedissonConfig();
        return Redisson.create(config);
    }

    @Bean
    @Primary
    public DistributedLockManager distributedLockManager(RedissonClient redissonClient) {
        return new RedisDistributedLock(redissonClient);
    }

    public Config buildRedissonConfig() {
        RedisTopology topology = redisProperties.resolvedTopology();
        Config config = new Config();

        // Exhaustive compile-time switch over RedisTopology (Constitutional Principle III)
        switch (topology) {
            case STANDALONE -> configureSingleServer(config);
            case SENTINEL -> configureSentinelServers(config);
            case CLUSTER -> configureClusterServers(config);
        }

        return config;
    }

    private void configureSingleServer(Config config) {
        String address = resolveStandaloneAddress();
        log.info("Configuring RedissonClient [topology=STANDALONE, address={}]", address);

        SingleServerConfig single = config.useSingleServer()
                .setAddress(address)
                .setConnectionMinimumIdleSize(redisProperties.getConnectionMinimumIdleSize())
                .setConnectionPoolSize(redisProperties.getConnectionPoolSize())
                .setTimeout(redisProperties.getTimeoutMs())
                .setRetryAttempts(redisProperties.getRetryAttempts())
                .setRetryInterval(redisProperties.getRetryIntervalMs());

        String password = redisProperties.getPassword();
        if (password != null && !password.isBlank()) {
            single.setPassword(password);
        }
    }

    private void configureSentinelServers(Config config) {
        RedisProperties.SentinelConfig sentinelCfg = redisProperties.getSentinel();
        String masterName = sentinelCfg.getMasterName();
        if (masterName == null || masterName.isBlank()) {
            throw new IllegalArgumentException("deltaflow.redis.sentinel.master-name must not be blank when topology=SENTINEL");
        }

        List<String> sentinelNodes = sentinelCfg.resolvedNodes();
        if (sentinelNodes.isEmpty()) {
            throw new IllegalArgumentException("deltaflow.redis.sentinel.nodes must define at least one sentinel address when topology=SENTINEL");
        }

        log.info("Configuring RedissonClient [topology=SENTINEL, master={}, nodes={}]", masterName, sentinelNodes);

        SentinelServersConfig sentinel = config.useSentinelServers()
                .setMasterName(masterName.trim())
                .addSentinelAddress(sentinelNodes.toArray(String[]::new))
                .setScanInterval(sentinelCfg.getScanIntervalMs())
                .setMasterConnectionMinimumIdleSize(redisProperties.getConnectionMinimumIdleSize())
                .setMasterConnectionPoolSize(redisProperties.getConnectionPoolSize())
                .setSlaveConnectionMinimumIdleSize(redisProperties.getConnectionMinimumIdleSize())
                .setSlaveConnectionPoolSize(redisProperties.getConnectionPoolSize())
                .setTimeout(redisProperties.getTimeoutMs())
                .setRetryAttempts(redisProperties.getRetryAttempts())
                .setRetryInterval(redisProperties.getRetryIntervalMs());

        String password = redisProperties.getPassword();
        if (password != null && !password.isBlank()) {
            sentinel.setPassword(password);
        }
    }

    private void configureClusterServers(Config config) {
        RedisProperties.ClusterConfig clusterCfg = redisProperties.getCluster();
        List<String> clusterNodes = clusterCfg.resolvedNodes();
        if (clusterNodes.isEmpty()) {
            throw new IllegalArgumentException("deltaflow.redis.cluster.nodes must define at least one node address when topology=CLUSTER");
        }

        log.info("Configuring RedissonClient [topology=CLUSTER, nodes={}]", clusterNodes);

        ClusterServersConfig cluster = config.useClusterServers()
                .addNodeAddress(clusterNodes.toArray(String[]::new))
                .setScanInterval(clusterCfg.getScanIntervalMs())
                .setMasterConnectionMinimumIdleSize(redisProperties.getConnectionMinimumIdleSize())
                .setMasterConnectionPoolSize(redisProperties.getConnectionPoolSize())
                .setSlaveConnectionMinimumIdleSize(redisProperties.getConnectionMinimumIdleSize())
                .setSlaveConnectionPoolSize(redisProperties.getConnectionPoolSize())
                .setTimeout(redisProperties.getTimeoutMs())
                .setRetryAttempts(redisProperties.getRetryAttempts())
                .setRetryInterval(redisProperties.getRetryIntervalMs());

        String password = redisProperties.getPassword();
        if (password != null && !password.isBlank()) {
            cluster.setPassword(password);
        }
    }

    private String resolveStandaloneAddress() {
        String configured = redisProperties.getAddress();
        if (configured != null && !configured.isBlank()) {
            return RedisProperties.ensureRedisPrefix(configured.trim());
        }
        if (springDataRedisUrl != null && !springDataRedisUrl.isBlank()) {
            return RedisProperties.ensureRedisPrefix(springDataRedisUrl.trim());
        }
        return RedisProperties.ensureRedisPrefix(redisHost + ":" + redisPort);
    }
}
