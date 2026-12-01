package io.deltaflow.common.datasource;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dynamic Spring {@link AbstractRoutingDataSource} implementing intelligent PostgreSQL
 * read/write split routing with round-robin replica selection and automatic primary failover.
 */
public class ReplicationRoutingDataSource extends AbstractRoutingDataSource {

    private static final Logger log = LoggerFactory.getLogger(ReplicationRoutingDataSource.class);

    private final DataSource primaryDataSource;
    private final List<DataSource> replicaDataSources;
    private final long replicaFailureCooldownMs;
    private final AtomicInteger replicaRoundRobinIndex = new AtomicInteger(0);
    private final AtomicLong replicaCooldownUntilEpochMs = new AtomicLong(0L);

    public ReplicationRoutingDataSource(
            DataSource primaryDataSource,
            List<DataSource> replicaDataSources,
            long replicaFailureCooldownMs
    ) {
        this.primaryDataSource = primaryDataSource;
        this.replicaDataSources = replicaDataSources != null ? List.copyOf(replicaDataSources) : List.of();
        this.replicaFailureCooldownMs = Math.max(0L, replicaFailureCooldownMs);

        Map<Object, Object> targetDataSources = new HashMap<>();
        targetDataSources.put(DataSourceType.PRIMARY, primaryDataSource);
        if (!this.replicaDataSources.isEmpty()) {
            targetDataSources.put(DataSourceType.REPLICA, this.replicaDataSources.get(0));
        }

        setTargetDataSources(targetDataSources);
        setDefaultTargetDataSource(primaryDataSource);
    }

    @Override
    protected Object determineCurrentLookupKey() {
        DataSourceType override = DatabaseRoutingContext.getOverride();
        if (override != null) {
            return override;
        }

        boolean isReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        if (isReadOnly && hasAvailableReplica()) {
            return DataSourceType.REPLICA;
        }
        return DataSourceType.PRIMARY;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return getConnectionWithFailover(null, null);
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return getConnectionWithFailover(username, password);
    }

    public boolean hasConfiguredReplicas() {
        return !replicaDataSources.isEmpty();
    }

    private boolean hasAvailableReplica() {
        if (replicaDataSources.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        return now >= replicaCooldownUntilEpochMs.get();
    }

    private Connection getConnectionWithFailover(String username, String password) throws SQLException {
        Object lookupKey = determineCurrentLookupKey();
        if (DataSourceType.REPLICA.equals(lookupKey)) {
            int count = replicaDataSources.size();
            int startIdx = Math.floorMod(replicaRoundRobinIndex.getAndIncrement(), count);

            SQLException lastException = null;
            for (int attempt = 0; attempt < count; attempt++) {
                DataSource replica = replicaDataSources.get((startIdx + attempt) % count);
                try {
                    return acquireValidReplicaConnection(replica, username, password);
                } catch (SQLException ex) {
                    lastException = ex;
                    evictBrokenReplicaPool(replica);
                    log.warn("Read-replica connection attempt {} of {} failed: {}", attempt + 1, count, ex.getMessage());
                }
            }

            if (replicaFailureCooldownMs > 0) {
                replicaCooldownUntilEpochMs.set(System.currentTimeMillis() + replicaFailureCooldownMs);
            }
            log.warn("All read replicas unavailable; falling back read-only query to PRIMARY DataSource. Last error: {}",
                    lastException != null ? lastException.getMessage() : "unknown");
        }

        return acquireConnection(primaryDataSource, username, password);
    }

    private Connection acquireValidReplicaConnection(DataSource replica, String username, String password) throws SQLException {
        Connection conn = acquireConnection(replica, username, password);
        try {
            if (!conn.isValid(1)) {
                throw new SQLException("Replica connection failed liveness validation (isValid=false)");
            }
            return conn;
        } catch (SQLException ex) {
            closeOrEvict(replica, conn);
            throw ex;
        } catch (Exception ex) {
            closeOrEvict(replica, conn);
            throw new SQLException("Unexpected error validating replica connection", ex);
        }
    }

    private void closeOrEvict(DataSource replica, Connection conn) {
        try {
            if (replica instanceof HikariDataSource hikari) {
                hikari.evictConnection(conn);
            } else {
                conn.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void evictBrokenReplicaPool(DataSource replica) {
        if (replica instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
            try {
                hikari.getHikariPoolMXBean().softEvictConnections();
            } catch (Exception ignored) {
            }
        }
    }

    private Connection acquireConnection(DataSource ds, String username, String password) throws SQLException {
        if (username != null || password != null) {
            return ds.getConnection(username, password);
        }
        return ds.getConnection();
    }
}
