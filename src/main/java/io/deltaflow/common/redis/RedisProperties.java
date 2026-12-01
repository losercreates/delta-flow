package io.deltaflow.common.redis;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Externalized configuration properties for multi-topology Redis / Redisson connectivity
 * under {@code deltaflow.redis.*}.
 */
@ConfigurationProperties(prefix = "deltaflow.redis")
public class RedisProperties {

    private String topology = "STANDALONE";
    private String address = "redis://localhost:6379";
    private String password = "";
    private int connectionMinimumIdleSize = 2;
    private int connectionPoolSize = 16;
    private int timeoutMs = 3000;
    private int retryAttempts = 3;
    private int retryIntervalMs = 1500;
    private SentinelConfig sentinel = new SentinelConfig();
    private ClusterConfig cluster = new ClusterConfig();

    public RedisTopology resolvedTopology() {
        return RedisTopology.fromString(topology);
    }

    public String getTopology() {
        return topology;
    }

    public void setTopology(String topology) {
        this.topology = topology;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public int getConnectionMinimumIdleSize() {
        return connectionMinimumIdleSize;
    }

    public void setConnectionMinimumIdleSize(int connectionMinimumIdleSize) {
        this.connectionMinimumIdleSize = connectionMinimumIdleSize;
    }

    public int getConnectionPoolSize() {
        return connectionPoolSize;
    }

    public void setConnectionPoolSize(int connectionPoolSize) {
        this.connectionPoolSize = connectionPoolSize;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public int getRetryAttempts() {
        return retryAttempts;
    }

    public void setRetryAttempts(int retryAttempts) {
        this.retryAttempts = retryAttempts;
    }

    public int getRetryIntervalMs() {
        return retryIntervalMs;
    }

    public void setRetryIntervalMs(int retryIntervalMs) {
        this.retryIntervalMs = retryIntervalMs;
    }

    public SentinelConfig getSentinel() {
        return sentinel;
    }

    public void setSentinel(SentinelConfig sentinel) {
        this.sentinel = sentinel;
    }

    public ClusterConfig getCluster() {
        return cluster;
    }

    public void setCluster(ClusterConfig cluster) {
        this.cluster = cluster;
    }

    public static List<String> parseNodeList(String nodesCsv) {
        if (nodesCsv == null || nodesCsv.isBlank()) {
            return Collections.emptyList();
        }
        return Arrays.stream(nodesCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(RedisProperties::ensureRedisPrefix)
                .toList();
    }

    public static String ensureRedisPrefix(String address) {
        if (address.startsWith("redis://") || address.startsWith("rediss://")) {
            return address;
        }
        return "redis://" + address;
    }

    public static class SentinelConfig {
        private String masterName = "mymaster";
        private String nodes = "";
        private int scanIntervalMs = 2000;

        public String getMasterName() {
            return masterName;
        }

        public void setMasterName(String masterName) {
            this.masterName = masterName;
        }

        public String getNodes() {
            return nodes;
        }

        public void setNodes(String nodes) {
            this.nodes = nodes;
        }

        public int getScanIntervalMs() {
            return scanIntervalMs;
        }

        public void setScanIntervalMs(int scanIntervalMs) {
            this.scanIntervalMs = scanIntervalMs;
        }

        public List<String> resolvedNodes() {
            return parseNodeList(nodes);
        }
    }

    public static class ClusterConfig {
        private String nodes = "";
        private int scanIntervalMs = 2000;

        public String getNodes() {
            return nodes;
        }

        public void setNodes(String nodes) {
            this.nodes = nodes;
        }

        public int getScanIntervalMs() {
            return scanIntervalMs;
        }

        public void setScanIntervalMs(int scanIntervalMs) {
            this.scanIntervalMs = scanIntervalMs;
        }

        public List<String> resolvedNodes() {
            return parseNodeList(nodes);
        }
    }
}
