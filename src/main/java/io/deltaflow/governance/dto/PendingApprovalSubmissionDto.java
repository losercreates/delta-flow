package io.deltaflow.governance.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Response returned with HTTP 202 Accepted when Four-Eyes Dual-Control intercepts
 * a critical intervention or retention purge and places it into PENDING_APPROVAL.
 */
public record PendingApprovalSubmissionDto(
        boolean pendingApproval,
        UUID approvalId,
        String actionType,
        String targetId,
        String status,
        String requestedBy,
        Instant expiresAt,
        String message
) {
}
