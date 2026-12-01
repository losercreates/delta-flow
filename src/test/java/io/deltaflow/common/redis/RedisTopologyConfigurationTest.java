package io.deltaflow.common.redis;

import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.ClusterServersConfig;
import org.redisson.config.Config;
import org.redisson.config.SentinelServersConfig;
import org.redisson.config.SingleServerConfig;
import org.testcontainers.containers.GenericContainer;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies Redisson multi-topology configuration builders across STANDALONE, SENTINEL,
 * and CLUSTER modes, along with validation diagnostics and live Testcontainers connectivity.
 */
class RedisTopologyConfigurationTest {

    static {
        System.setProperty("api.version", "1.44");
        System.setProperty("docker.api.version", "1.44");
        System.setProperty("docker.io.api.version", "1.44");
        System.setProperty("DOCKER_API_VERSION", "1.44");
    }

    @Test
    void shouldResolveRedisTopologyEnumWithStrictValidation() {
        assertThat(RedisTopology.fromString(null)).isEqualTo(RedisTopology.STANDALONE);
        assertThat(RedisTopology.fromString("  ")).isEqualTo(RedisTopology.STANDALONE);
        assertThat(RedisTopology.fromString("standalone")).isEqualTo(RedisTopology.STANDALONE);
        assertThat(RedisTopology.fromString("SENTINEL")).isEqualTo(RedisTopology.SENTINEL);
        assertThat(RedisTopology.fromString(" cluster ")).isEqualTo(RedisTopology.CLUSTER);

        assertThatThrownBy(() -> RedisTopology.fromString("invalid-mode"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported deltaflow.redis.topology");
    }

    @Test
    void shouldBuildStandaloneConfigurationWithAddressAndFallbacks() {
        RedisProperties props = new RedisProperties();
        props.setTopology("STANDALONE");
        props.setAddress("redis-primary.internal:6379");
        props.setPassword("secret-pass");
        props.setConnectionPoolSize(24);
        props.setConnectionMinimumIdleSize(4);

        RedissonConfig factory = new RedissonConfig(props, null, "localhost", 6379);
        Config config = factory.buildRedissonConfig();

        assertThat(config.isSingleConfig()).isTrue();
        SingleServerConfig single = config.useSingleServer();
        assertThat(single.getAddress()).isEqualTo("redis://redis-primary.internal:6379");
        assertThat(single.getPassword()).isEqualTo("secret-pass");
        assertThat(single.getConnectionPoolSize()).isEqualTo(24);
        assertThat(single.getConnectionMinimumIdleSize()).isEqualTo(4);

        // Fallback when deltaflow.redis.address is blank
        RedisProperties fallbackProps = new RedisProperties();
        fallbackProps.setAddress("");
        fallbackProps.setPassword("  ");

        RedissonConfig hostFallbackFactory = new RedissonConfig(fallbackProps, null, "redis-svc", 6380);
        Config hostFallbackConfig = hostFallbackFactory.buildRedissonConfig();
        assertThat(hostFallbackConfig.useSingleServer().getAddress()).isEqualTo("redis://redis-svc:6380");
        assertThat(hostFallbackConfig.useSingleServer().getPassword()).isNull();
    }

    @Test
    void shouldBuildSentinelConfigurationWithMasterAndNodes() {
        RedisProperties props = new RedisProperties();
        props.setTopology("sentinel");
        props.setPassword("sentinel-secret");
        props.getSentinel().setMasterName("deltaflow-master");
        props.getSentinel().setNodes("sentinel-1:26379, redis://sentinel-2:26379 , rediss://sentinel-3:26379");
        props.getSentinel().setScanIntervalMs(1500);

        RedissonConfig factory = new RedissonConfig(props, null, "localhost", 6379);
        Config config = factory.buildRedissonConfig();

        assertThat(config.isSentinelConfig()).isTrue();
        SentinelServersConfig sentinel = config.useSentinelServers();
        assertThat(sentinel.getMasterName()).isEqualTo("deltaflow-master");
        assertThat(sentinel.getSentinelAddresses()).containsExactly(
                "redis://sentinel-1:26379",
                "redis://sentinel-2:26379",
                "rediss://sentinel-3:26379"
        );
        assertThat(sentinel.getScanInterval()).isEqualTo(1500);
        assertThat(sentinel.getPassword()).isEqualTo("sentinel-secret");
    }

    @Test
    void shouldFailFastWhenSentinelConfigurationIsIncomplete() {
        RedisProperties missingNodes = new RedisProperties();
        missingNodes.setTopology("SENTINEL");
        missingNodes.getSentinel().setNodes("");

        RedissonConfig factory = new RedissonConfig(missingNodes, null, "localhost", 6379);
        assertThatThrownBy(factory::buildRedissonConfig)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("deltaflow.redis.sentinel.nodes");

        RedisProperties missingMaster = new RedisProperties();
        missingMaster.setTopology("SENTINEL");
        missingMaster.getSentinel().setNodes("redis://sentinel-1:26379");
        missingMaster.getSentinel().setMasterName("  ");

        RedissonConfig missingMasterFactory = new RedissonConfig(missingMaster, null, "localhost", 6379);
        assertThatThrownBy(missingMasterFactory::buildRedissonConfig)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("deltaflow.redis.sentinel.master-name");
    }

    @Test
    void shouldBuildClusterConfigurationWithShardNodes() {
        RedisProperties props = new RedisProperties();
        props.setTopology("CLUSTER");
        props.setPassword("cluster-secret");
        props.getCluster().setNodes("redis-node-0:7000, redis://redis-node-1:7001, redis-node-2:7002");
        props.getCluster().setScanIntervalMs(3000);

        RedissonConfig factory = new RedissonConfig(props, null, "localhost", 6379);
        Config config = factory.buildRedissonConfig();

        assertThat(config.isClusterConfig()).isTrue();
        ClusterServersConfig cluster = config.useClusterServers();
        assertThat(cluster.getNodeAddresses()).containsExactly(
                "redis://redis-node-0:7000",
                "redis://redis-node-1:7001",
                "redis://redis-node-2:7002"
        );
        assertThat(cluster.getScanInterval()).isEqualTo(3000);
        assertThat(cluster.getPassword()).isEqualTo("cluster-secret");
    }

    @Test
    void shouldFailFastWhenClusterNodesAreMissing() {
        RedisProperties missingClusterNodes = new RedisProperties();
        missingClusterNodes.setTopology("CLUSTER");
        missingClusterNodes.getCluster().setNodes(" ");

        RedissonConfig factory = new RedissonConfig(missingClusterNodes, null, "localhost", 6379);
        assertThatThrownBy(factory::buildRedissonConfig)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("deltaflow.redis.cluster.nodes");
    }

    @Test
    void shouldConnectLiveStandaloneClientAgainstRedisContainer() throws InterruptedException {
        try (GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)) {
            redis.start();

            RedisProperties props = new RedisProperties();
            props.setTopology("STANDALONE");
            props.setAddress("redis://" + redis.getHost() + ":" + redis.getFirstMappedPort());

            RedissonConfig factory = new RedissonConfig(props, null, "localhost", 6379);
            RedissonClient client = Redisson.create(factory.buildRedissonConfig());
            try {
                RBucket<String> bucket = client.getBucket("deltaflow:topology:smoke");
                bucket.set("active");
                assertThat(bucket.get()).isEqualTo("active");

                RLock lock = client.getLock("deltaflow:topology:lock");
                assertThat(lock.tryLock(1, 5, TimeUnit.SECONDS)).isTrue();
                lock.unlock();
            } finally {
                client.shutdown();
            }
        }
    }
}
