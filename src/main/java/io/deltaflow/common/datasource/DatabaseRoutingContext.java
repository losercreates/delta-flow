package io.deltaflow.common.datasource;

/**
 * Thread-local routing override holder allowing explicit read-your-writes execution
 * against the {@link DataSourceType#PRIMARY} database even inside read-only contexts.
 */
public final class DatabaseRoutingContext {

    private static final ThreadLocal<DataSourceType> CONTEXT_OVERRIDE = new ThreadLocal<>();

    private DatabaseRoutingContext() {
    }

    /**
     * Forces subsequent database operations on the current thread to route to the PRIMARY DataSource.
     */
    public static void forcePrimary() {
        CONTEXT_OVERRIDE.set(DataSourceType.PRIMARY);
    }

    /**
     * Returns the active thread-local DataSource override, or {@code null} if none is set.
     */
    public static DataSourceType getOverride() {
        return CONTEXT_OVERRIDE.get();
    }

    /**
     * Clears any thread-local DataSource routing override. Must be called in a {@code finally} block.
     */
    public static void clear() {
        CONTEXT_OVERRIDE.remove();
    }
}
