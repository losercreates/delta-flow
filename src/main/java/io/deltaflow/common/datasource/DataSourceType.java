package io.deltaflow.common.datasource;

/**
 * Logical target DataSource keys for dynamic read/write database split routing.
 */
public enum DataSourceType {
    /**
     * Authoritative primary database handling all transactional writes, WAL entries, and locks.
     */
    PRIMARY,

    /**
     * Read-only replica pool serving forensics queries, DAG inspection, and audit exports.
     */
    REPLICA
}
