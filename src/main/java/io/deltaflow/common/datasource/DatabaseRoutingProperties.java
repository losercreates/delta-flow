package io.deltaflow.common.datasource;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Externalized configuration properties for PostgreSQL read/write split DataSource routing
 * under {@code deltaflow.datasource.*}.
 */
@ConfigurationProperties(prefix = "deltaflow.datasource")
public class DatabaseRoutingProperties {

    private RoutingConfig routing = new RoutingConfig();
    private PoolConfig primary = new PoolConfig();
    private List<PoolConfig> replicas = new ArrayList<>();

    public RoutingConfig getRouting() {
        return routing;
    }

    public void setRouting(RoutingConfig routing) {
        this.routing = routing;
    }

    public PoolConfig getPrimary() {
        return primary;
    }

    public void setPrimary(PoolConfig primary) {
        this.primary = primary;
    }

    public List<PoolConfig> getReplicas() {
        return replicas;
    }

    public void setReplicas(List<PoolConfig> replicas) {
        this.replicas = replicas != null ? replicas : new ArrayList<>();
    }

    public static class RoutingConfig {
        private boolean enabled = true;
        private long replicaFailureCooldownMs = 5000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getReplicaFailureCooldownMs() {
            return replicaFailureCooldownMs;
        }

        public void setReplicaFailureCooldownMs(long replicaFailureCooldownMs) {
            this.replicaFailureCooldownMs = replicaFailureCooldownMs;
        }
    }

    public static class PoolConfig {
        private String url;
        private String username;
        private String password;
        private String driverClassName = "org.postgresql.Driver";
        private int maximumPoolSize = 20;
        private int minimumIdle = 5;
        private long idleTimeout = 300000L;
        private Long connectionTimeout;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getDriverClassName() {
            return driverClassName;
        }

        public void setDriverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
        }

        public int getMaximumPoolSize() {
            return maximumPoolSize;
        }

        public void setMaximumPoolSize(int maximumPoolSize) {
            this.maximumPoolSize = maximumPoolSize;
        }

        public int getMinimumIdle() {
            return minimumIdle;
        }

        public void setMinimumIdle(int minimumIdle) {
            this.minimumIdle = minimumIdle;
        }

        public long getIdleTimeout() {
            return idleTimeout;
        }

        public void setIdleTimeout(long idleTimeout) {
            this.idleTimeout = idleTimeout;
        }

        public Long getConnectionTimeout() {
            return connectionTimeout;
        }

        public void setConnectionTimeout(Long connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
        }
    }
}
