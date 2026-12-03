package io.deltaflow.governance.dto;

import io.deltaflow.governance.domain.GovernanceApprovalRequest;

import java.time.Instant;
import java.util.UUID;

public record GovernanceApprovalDto(
        UUID approvalId,
        String actionType,
        String targetId,
        String payloadJson,
        String justification,
        String requestedBy,
        String approvedBy,
        String status,
        String decisionReason,
        String resultSummary,
        Instant createdAt,
        Instant expiresAt,
        Instant decidedAt
) {
    public static GovernanceApprovalDto from(GovernanceApprovalRequest entity) {
        return new GovernanceApprovalDto(
                entity.getApprovalId(),
                entity.getActionType().name(),
                entity.getTargetId(),
                entity.getPayloadJson(),
                entity.getJustification(),
                entity.getRequestedBy(),
                entity.getApprovedBy(),
                entity.getStatus().name(),
                entity.getDecisionReason(),
                entity.getResultSummary(),
                entity.getCreatedAt(),
                entity.getExpiresAt(),
                entity.getDecidedAt()
        );
    }
}
