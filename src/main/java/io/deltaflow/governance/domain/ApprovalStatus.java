package io.deltaflow.governance.domain;

/**
 * Lifecycle states of a Dual-Control (Four-Eyes) approval request.
 */
public enum ApprovalStatus {
    PENDING_APPROVAL,
    APPROVED,
    EXECUTED,
    REJECTED,
    EXPIRED,
    FAILED
}
