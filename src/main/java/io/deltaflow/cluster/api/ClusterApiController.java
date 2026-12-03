package io.deltaflow.cluster.api;

import io.deltaflow.cluster.domain.*;
import io.deltaflow.cluster.service.ClusterLeaderElectionService;
import io.deltaflow.cluster.service.IdempotencyRetentionService;
import io.deltaflow.governance.service.GovernanceApprovalService;
import io.deltaflow.outbox.service.OutboxLeaseRecoveryReaper;
import io.deltaflow.security.domain.SecurityPrincipal;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/cluster")
public class ClusterApiController {

    private final ClusterLeaderElectionService leaderElectionService;
    private final IdempotencyRetentionService retentionService;
    private final OutboxLeaseRecoveryReaper outboxLeaseRecoveryReaper;
    private final GovernanceApprovalService governanceApprovalService;

    @Autowired
    public ClusterApiController(
            ClusterLeaderElectionService leaderElectionService,
            IdempotencyRetentionService retentionService,
            OutboxLeaseRecoveryReaper outboxLeaseRecoveryReaper,
            @Autowired(required = false) GovernanceApprovalService governanceApprovalService
    ) {
        this.leaderElectionService = leaderElectionService;
        this.retentionService = retentionService;
        this.outboxLeaseRecoveryReaper = outboxLeaseRecoveryReaper;
        this.governanceApprovalService = governanceApprovalService;
    }

    @GetMapping("/nodes")
    public ResponseEntity<List<ClusterNodeDto>> getClusterNodes() {
        return ResponseEntity.ok(leaderElectionService.getClusterNodes());
    }

    @GetMapping("/leader")
    public ResponseEntity<LeaderStatusDto> getLeaderStatus() {
        return ResponseEntity.ok(leaderElectionService.getLeaderStatus());
    }

    @GetMapping("/retention/status")
    public ResponseEntity<RetentionSummaryDto> getRetentionStatus() {
        return ResponseEntity.ok(retentionService.getRetentionSummary());
    }

    @PostMapping("/retention/trigger")
    public ResponseEntity<?> triggerRetention(
            @Valid @RequestBody RetentionTriggerRequest request
    ) {
        if (governanceApprovalService != null && governanceApprovalService.isFourEyesEnabled()) {
            String initiator = resolvePrincipalId(request.operatorId());
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(governanceApprovalService.queueRetentionPurge(request, initiator));
        }

        RetentionSummaryDto summary = retentionService.pruneExpiredRecords(
                request.retentionDays(),
                request.batchSize(),
                request.operatorId(),
                request.justification()
        );
        return ResponseEntity.ok(summary);
    }

    private String resolvePrincipalId(String fallback) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof SecurityPrincipal sp) {
            return sp.principalId();
        }
        return fallback;
    }

    @PostMapping("/outbox/reclaim-leases")
    public ResponseEntity<OutboxLeaseReclaimResult> triggerOutboxLeaseReclamation() {
        return ResponseEntity.ok(outboxLeaseRecoveryReaper.runReaperScan());
    }
}
