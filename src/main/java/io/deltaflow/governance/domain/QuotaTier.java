package io.deltaflow.governance.domain;

/**
 * Multi-tier throughput classification defining sustained and burst rate capacities per tenant.
 */
public enum QuotaTier {
    STANDARD(100L, 200L),
    GROWTH(1000L, 2000L),
    ENTERPRISE(5000L, 10000L),
    CUSTOM(100L, 200L);

    private final long defaultSustainedRate;
    private final long defaultBurstCapacity;

    QuotaTier(long defaultSustainedRate, long defaultBurstCapacity) {
        this.defaultSustainedRate = defaultSustainedRate;
        this.defaultBurstCapacity = defaultBurstCapacity;
    }

    public long getDefaultSustainedRate() {
        return defaultSustainedRate;
    }

    public long getDefaultBurstCapacity() {
        return defaultBurstCapacity;
    }

    public static QuotaTier fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Quota tier must not be blank");
        }
        return switch (value.trim().toUpperCase()) {
            case "STANDARD" -> STANDARD;
            case "GROWTH" -> GROWTH;
            case "ENTERPRISE" -> ENTERPRISE;
            case "CUSTOM" -> CUSTOM;
            default -> throw new IllegalArgumentException("Unsupported quota tier: " + value);
        };
    }
}
