package io.deltaflow.common.redis;

/**
 * Supported Redis deployment topologies for Redisson distributed coordination.
 */
public enum RedisTopology {
    STANDALONE,
    SENTINEL,
    CLUSTER;

    /**
     * Resolves a topology string into a {@link RedisTopology} enum value using strict matching.
     *
     * @param value configured topology string (defaults to STANDALONE when null or blank)
     * @return resolved RedisTopology
     * @throws IllegalArgumentException if an unknown non-blank topology name is provided
     */
    public static RedisTopology fromString(String value) {
        if (value == null || value.isBlank()) {
            return STANDALONE;
        }
        return switch (value.trim().toUpperCase()) {
            case "STANDALONE" -> STANDALONE;
            case "SENTINEL" -> SENTINEL;
            case "CLUSTER" -> CLUSTER;
            default -> throw new IllegalArgumentException(
                    "Unsupported deltaflow.redis.topology value: '" + value + "'. Expected one of: STANDALONE, SENTINEL, CLUSTER");
        };
    }
}
