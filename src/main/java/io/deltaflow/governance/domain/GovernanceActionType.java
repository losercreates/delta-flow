package io.deltaflow.governance.domain;

/**
 * Critical operational actions eligible for Dual-Control (Four-Eyes) governance.
 */
public enum GovernanceActionType {
    SAGA_FORCE_COMPENSATE,
    SAGA_FORCE_RETRY,
    RETENTION_PURGE,
    TENANT_QUOTA_OVERRIDE;

    public static GovernanceActionType fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Governance actionType must not be blank");
        }
        return switch (value.trim().toUpperCase()) {
            case "SAGA_FORCE_COMPENSATE" -> SAGA_FORCE_COMPENSATE;
            case "SAGA_FORCE_RETRY" -> SAGA_FORCE_RETRY;
            case "RETENTION_PURGE" -> RETENTION_PURGE;
            case "TENANT_QUOTA_OVERRIDE" -> TENANT_QUOTA_OVERRIDE;
            default -> throw new IllegalArgumentException("Unsupported governance actionType: " + value);
        };
    }
}
