package io.deltaflow.governance.api;

import io.deltaflow.governance.dto.*;
import io.deltaflow.governance.service.AutomatedDeadLetterReplayScheduler;
import io.deltaflow.governance.service.GovernanceApprovalService;
import io.deltaflow.governance.service.TenantQuotaService;
import io.deltaflow.security.domain.SecurityPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/governance")
@CrossOrigin(origins = "*")
public class GovernanceApiController {

    private final TenantQuotaService tenantQuotaService;
    private final GovernanceApprovalService approvalService;
    private final AutomatedDeadLetterReplayScheduler replayScheduler;

    public GovernanceApiController(
            TenantQuotaService tenantQuotaService,
            GovernanceApprovalService approvalService,
            AutomatedDeadLetterReplayScheduler replayScheduler
    ) {
        this.tenantQuotaService = tenantQuotaService;
        this.approvalService = approvalService;
        this.replayScheduler = replayScheduler;
    }

    @GetMapping("/quotas")
    public ResponseEntity<List<TenantQuotaPolicyDto>> listQuotas() {
        return ResponseEntity.ok(tenantQuotaService.listQuotas());
    }

    @GetMapping("/quotas/{tenantId}")
    public ResponseEntity<TenantQuotaPolicyDto> getQuota(@PathVariable String tenantId) {
        return ResponseEntity.ok(tenantQuotaService.getEffectiveQuota(tenantId));
    }

    @PutMapping("/quotas/{tenantId}")
    public ResponseEntity<TenantQuotaPolicyDto> upsertQuota(
            @PathVariable String tenantId,
            @Valid @RequestBody UpdateTenantQuotaRequest request
    ) {
        try {
            String principal = resolveAuthenticatedPrincipalId();
            return ResponseEntity.ok(tenantQuotaService.upsertQuota(tenantId, request, principal));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/approvals")
    public ResponseEntity<List<GovernanceApprovalDto>> listApprovals(
            @RequestParam(required = false) String status
    ) {
        try {
            return ResponseEntity.ok(approvalService.listApprovals(status));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid approval status filter: " + status, ex);
        }
    }

    @PostMapping("/approvals")
    public ResponseEntity<GovernanceApprovalDto> createApprovalRequest(
            @Valid @RequestBody CreateApprovalRequestDto request
    ) {
        try {
            String principal = resolveAuthenticatedPrincipalId();
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(approvalService.submitGenericRequest(request, principal));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/approvals/{approvalId}/approve")
    public ResponseEntity<GovernanceApprovalDto> approveRequest(
            @PathVariable UUID approvalId,
            @Valid @RequestBody(required = false) ApprovalDecisionRequest request
    ) {
        String principal = resolveAuthenticatedPrincipalId();
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(approvalService.approve(approvalId, principal, reason));
    }

    @PostMapping("/approvals/{approvalId}/reject")
    public ResponseEntity<GovernanceApprovalDto> rejectRequest(
            @PathVariable UUID approvalId,
            @Valid @RequestBody(required = false) ApprovalDecisionRequest request
    ) {
        String principal = resolveAuthenticatedPrincipalId();
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(approvalService.reject(approvalId, principal, reason));
    }

    @GetMapping("/dlq-scheduler/status")
    public ResponseEntity<ReplaySchedulerStatusDto> getReplaySchedulerStatus() {
        return ResponseEntity.ok(replayScheduler.getStatus());
    }

    @PostMapping("/dlq-scheduler/pause")
    public ResponseEntity<ReplaySchedulerStatusDto> pauseReplayScheduler(
            @Valid @RequestBody(required = false) ReplaySchedulerPauseRequest request
    ) {
        String principal = resolveAuthenticatedPrincipalId();
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(replayScheduler.pause(principal, reason));
    }

    @PostMapping("/dlq-scheduler/resume")
    public ResponseEntity<ReplaySchedulerStatusDto> resumeReplayScheduler() {
        return ResponseEntity.ok(replayScheduler.resume(resolveAuthenticatedPrincipalId()));
    }

    @PostMapping("/dlq-scheduler/run-now")
    public ResponseEntity<ReplayCycleResultDto> runReplaySchedulerNow() {
        return ResponseEntity.ok(replayScheduler.runReplayCycle());
    }

    private String resolveAuthenticatedPrincipalId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof SecurityPrincipal sp) {
            return sp.principalId();
        }
        if (auth != null && auth.getName() != null) {
            return auth.getName();
        }
        return "system";
    }
}
