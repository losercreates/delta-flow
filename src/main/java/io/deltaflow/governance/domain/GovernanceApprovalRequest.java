package io.deltaflow.governance.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Persisted Dual-Control (Four-Eyes) approval request awaiting independent second-operator sign-off.
 */
@Entity
@Table(name = "governance_approval_requests", indexes = {
        @Index(name = "idx_governance_approvals_status_expires", columnList = "status, expires_at"),
        @Index(name = "idx_governance_approvals_requester", columnList = "requested_by, status")
})
public class GovernanceApprovalRequest {

    @Id
    @Column(name = "approval_id", nullable = false)
    private UUID approvalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", length = 64, nullable = false)
    private GovernanceActionType actionType;

    @Column(name = "target_id", length = 128, nullable = false)
    private String targetId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", columnDefinition = "jsonb", nullable = false)
    private String payloadJson;

    @Column(name = "justification", length = 512, nullable = false)
    private String justification;

    @Column(name = "requested_by", length = 128, nullable = false)
    private String requestedBy;

    @Column(name = "approved_by", length = 128)
    private String approvedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 32, nullable = false)
    private ApprovalStatus status = ApprovalStatus.PENDING_APPROVAL;

    @Column(name = "decision_reason", length = 512)
    private String decisionReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_summary", columnDefinition = "jsonb")
    private String resultSummary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;

    public GovernanceApprovalRequest() {
    }

    public GovernanceApprovalRequest(
            UUID approvalId,
            GovernanceActionType actionType,
            String targetId,
            String payloadJson,
            String justification,
            String requestedBy,
            Instant expiresAt
    ) {
        this.approvalId = approvalId != null ? approvalId : UUID.randomUUID();
        this.actionType = actionType;
        this.targetId = targetId;
        this.payloadJson = (payloadJson != null && !payloadJson.isBlank()) ? payloadJson : "{}";
        this.justification = justification;
        this.requestedBy = requestedBy;
        this.status = ApprovalStatus.PENDING_APPROVAL;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    @PrePersist
    public void onPrePersist() {
        if (approvalId == null) {
            approvalId = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (payloadJson == null || payloadJson.isBlank()) {
            payloadJson = "{}";
        }
        if (status == null) {
            status = ApprovalStatus.PENDING_APPROVAL;
        }
    }

    public boolean isExpiredAt(Instant reference) {
        return expiresAt != null && expiresAt.isBefore(reference);
    }

    public UUID getApprovalId() {
        return approvalId;
    }

    public void setApprovalId(UUID approvalId) {
        this.approvalId = approvalId;
    }

    public GovernanceActionType getActionType() {
        return actionType;
    }

    public void setActionType(GovernanceActionType actionType) {
        this.actionType = actionType;
    }

    public String getTargetId() {
        return targetId;
    }

    public void setTargetId(String targetId) {
        this.targetId = targetId;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public void setPayloadJson(String payloadJson) {
        this.payloadJson = payloadJson;
    }

    public String getJustification() {
        return justification;
    }

    public void setJustification(String justification) {
        this.justification = justification;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    public void setRequestedBy(String requestedBy) {
        this.requestedBy = requestedBy;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(String approvedBy) {
        this.approvedBy = approvedBy;
    }

    public ApprovalStatus getStatus() {
        return status;
    }

    public void setStatus(ApprovalStatus status) {
        this.status = status;
    }

    public String getDecisionReason() {
        return decisionReason;
    }

    public void setDecisionReason(String decisionReason) {
        this.decisionReason = decisionReason;
    }

    public String getResultSummary() {
        return resultSummary;
    }

    public void setResultSummary(String resultSummary) {
        this.resultSummary = resultSummary;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(Instant decidedAt) {
        this.decidedAt = decidedAt;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }
}
