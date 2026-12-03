package io.deltaflow.governance.repository;

import io.deltaflow.governance.domain.ApprovalStatus;
import io.deltaflow.governance.domain.GovernanceApprovalRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GovernanceApprovalRepository extends JpaRepository<GovernanceApprovalRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM GovernanceApprovalRequest g WHERE g.approvalId = :approvalId")
    Optional<GovernanceApprovalRequest> findByIdForUpdate(@Param("approvalId") UUID approvalId);

    List<GovernanceApprovalRequest> findAllByOrderByCreatedAtDesc();

    List<GovernanceApprovalRequest> findByStatusOrderByCreatedAtDesc(ApprovalStatus status);

    @Modifying
    @Query("""
        UPDATE GovernanceApprovalRequest g
        SET g.status = io.deltaflow.governance.domain.ApprovalStatus.EXPIRED,
            g.decidedAt = :now,
            g.decisionReason = COALESCE(g.decisionReason, 'Approval SLA window elapsed')
        WHERE g.status = io.deltaflow.governance.domain.ApprovalStatus.PENDING_APPROVAL
          AND g.expiresAt < :now
    """)
    int expireOverduePendingRequests(@Param("now") Instant now);
}
