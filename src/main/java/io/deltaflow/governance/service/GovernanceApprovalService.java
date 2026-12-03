package io.deltaflow.governance.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.deltaflow.cluster.domain.RetentionSummaryDto;
import io.deltaflow.cluster.domain.RetentionTriggerRequest;
import io.deltaflow.cluster.service.IdempotencyRetentionService;
import io.deltaflow.common.audit.AuditLogger;
import io.deltaflow.dashboard.dto.OperatorInterventionRequest;
import io.deltaflow.dashboard.dto.OperatorInterventionResult;
import io.deltaflow.dashboard.service.DashboardEventBroadcaster;
import io.deltaflow.dashboard.service.OperatorInterventionService;
import io.deltaflow.governance.domain.ApprovalStatus;
import io.deltaflow.governance.domain.GovernanceActionType;
import io.deltaflow.governance.domain.GovernanceApprovalRequest;
import io.deltaflow.governance.dto.*;
import io.deltaflow.governance.repository.GovernanceApprovalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Dual-Control ("Four-Eyes") Governance Orchestrator.
 * Intercepts critical financial state overrides and retention purges when enabled,
 * enforcing distinct second-admin sign-off, SLA expiration, pessimistic concurrency locks,
 * and tamper-evident audit logging.
 */
@Service
public class GovernanceApprovalService {

    private static final Logger log = LoggerFactory.getLogger(GovernanceApprovalService.class);

    private final GovernanceApprovalRepository approvalRepository;
    private final OperatorInterventionService interventionService;
    private final IdempotencyRetentionService retentionService;
    private final TenantQuotaService tenantQuotaService;
    private final AuditLogger auditLogger;
    private final ObjectMapper objectMapper;
    private final DashboardEventBroadcaster eventBroadcaster;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewTransactionTemplate;

    @Value("${deltaflow.governance.four-eyes.enabled:false}")
    private boolean fourEyesEnabled;

    @Value("${deltaflow.governance.four-eyes.expiration-minutes:60}")
    private int expirationMinutes;

    @Autowired
    public GovernanceApprovalService(
            GovernanceApprovalRepository approvalRepository,
            OperatorInterventionService interventionService,
            IdempotencyRetentionService retentionService,
            TenantQuotaService tenantQuotaService,
            AuditLogger auditLogger,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @Autowired(required = false) DashboardEventBroadcaster eventBroadcaster
    ) {
        this.approvalRepository = approvalRepository;
        this.interventionService = interventionService;
        this.retentionService = retentionService;
        this.tenantQuotaService = tenantQuotaService;
        this.auditLogger = auditLogger;
        this.objectMapper = objectMapper;
        this.eventBroadcaster = eventBroadcaster;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public boolean isFourEyesEnabled() {
        return fourEyesEnabled;
    }

    public List<GovernanceApprovalDto> listApprovals(String statusFilter) {
        return transactionTemplate.execute(tx -> {
            Instant now = Instant.now();
            int expiredCount = approvalRepository.expireOverduePendingRequests(now);
            if (expiredCount > 0) {
                log.info("Swept {} overdue Four-Eyes approval request(s) to EXPIRED", expiredCount);
            }

            List<GovernanceApprovalRequest> list;
            if (statusFilter != null && !statusFilter.isBlank()) {
                ApprovalStatus targetStatus = ApprovalStatus.valueOf(statusFilter.trim().toUpperCase());
                list = approvalRepository.findByStatusOrderByCreatedAtDesc(targetStatus);
            } else {
                list = approvalRepository.findAllByOrderByCreatedAtDesc();
            }

            return list.stream().map(GovernanceApprovalDto::from).toList();
        });
    }

    public PendingApprovalSubmissionDto queueSagaIntervention(
            UUID sagaId,
            OperatorInterventionRequest request,
            String initiatorPrincipal
    ) {
        GovernanceActionType actionType = "FORCE_RETRY".equalsIgnoreCase(request.action().trim())
                ? GovernanceActionType.SAGA_FORCE_RETRY
                : GovernanceActionType.SAGA_FORCE_COMPENSATE;

        String payload = toJson(request);
        String requester = resolveInitiator(initiatorPrincipal, request.operatorId());
        return createPendingRequest(actionType, sagaId.toString(), payload, request.justification(), requester);
    }

    public PendingApprovalSubmissionDto queueRetentionPurge(
            RetentionTriggerRequest request,
            String initiatorPrincipal
    ) {
        String payload = toJson(request);
        String requester = resolveInitiator(initiatorPrincipal, request.operatorId());
        return createPendingRequest(
                GovernanceActionType.RETENTION_PURGE,
                "idempotency-retention-sweep",
                payload,
                request.justification(),
                requester
        );
    }

    public GovernanceApprovalDto submitGenericRequest(CreateApprovalRequestDto dto, String initiatorPrincipal) {
        GovernanceActionType actionType = GovernanceActionType.fromString(dto.actionType());
        String requester = resolveInitiator(initiatorPrincipal, "operator");
        String payload = (dto.payloadJson() != null && !dto.payloadJson().isBlank()) ? dto.payloadJson() : "{}";

        PendingApprovalSubmissionDto queued = createPendingRequest(
                actionType,
                dto.targetId().trim(),
                payload,
                dto.justification().trim(),
                requester
        );

        return GovernanceApprovalDto.from(approvalRepository.findById(queued.approvalId()).orElseThrow());
    }

    private record ApprovalAttemptOutcome(
            GovernanceApprovalDto executedDto,
            boolean expired,
            Instant expiredAt
    ) {}

    public GovernanceApprovalDto approve(UUID approvalId, String approverPrincipal, String reason) {
        String safeApprover = (approverPrincipal != null && !approverPrincipal.isBlank())
                ? approverPrincipal.trim()
                : "unknown-approver";

        ApprovalAttemptOutcome outcome;
        try {
            outcome = transactionTemplate.execute(tx -> {
                GovernanceApprovalRequest entity = approvalRepository.findByIdForUpdate(approvalId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval request not found: " + approvalId));

                if (entity.getStatus() != ApprovalStatus.PENDING_APPROVAL) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Approval request is already finalized with status: " + entity.getStatus()
                    );
                }

                Instant now = Instant.now();
                if (entity.isExpiredAt(now)) {
                    // Commit EXPIRED state cleanly inside T1 before throwing outside the transaction
                    entity.setStatus(ApprovalStatus.EXPIRED);
                    entity.setDecidedAt(now);
                    entity.setDecisionReason("Approval SLA window elapsed before co-signing");
                    approvalRepository.save(entity);

                    auditLogger.logEvent("APPROVAL_EXPIRED", safeApprover, entity.getTargetId(), Map.of(
                            "approvalId", approvalId.toString(),
                            "actionType", entity.getActionType().name(),
                            "expiresAt", entity.getExpiresAt().toString()
                    ));
                    return new ApprovalAttemptOutcome(null, true, entity.getExpiresAt());
                }

                if (safeApprover.equalsIgnoreCase(entity.getRequestedBy())) {
                    auditLogger.logEvent("APPROVAL_SELF_SIGN_REJECTED", safeApprover, entity.getTargetId(), Map.of(
                            "approvalId", approvalId.toString(),
                            "actionType", entity.getActionType().name(),
                            "requestedBy", entity.getRequestedBy(),
                            "attemptedBy", safeApprover
                    ));
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Four-Eyes Violation: Initiator '" + entity.getRequestedBy() + "' cannot co-sign their own request"
                    );
                }

                entity.setApprovedBy(safeApprover);
                entity.setDecidedAt(now);
                entity.setDecisionReason((reason != null && !reason.isBlank()) ? reason.trim() : "Approved by independent operator");

                Object executionResult;
                try {
                    executionResult = dispatchAction(entity, safeApprover);
                } catch (ResponseStatusException rse) {
                    throw new ActionExecutionFailureException(rse);
                } catch (Exception ex) {
                    throw new ActionExecutionFailureException(
                            new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Approved execution failed: " + ex.getMessage(), ex)
                    );
                }

                entity.setStatus(ApprovalStatus.EXECUTED);
                entity.setResultSummary(toJson(executionResult));
                GovernanceApprovalRequest saved = approvalRepository.save(entity);

                Map<String, Object> auditDetails = new HashMap<>();
                auditDetails.put("approvalId", approvalId.toString());
                auditDetails.put("actionType", entity.getActionType().name());
                auditDetails.put("targetId", entity.getTargetId());
                auditDetails.put("requestedBy", entity.getRequestedBy());
                auditDetails.put("approvedBy", safeApprover);
                auditDetails.put("status", "EXECUTED");
                auditLogger.logEvent("APPROVAL_GRANTED", safeApprover, entity.getTargetId(), auditDetails);

                if (eventBroadcaster != null) {
                    eventBroadcaster.broadcast("APPROVAL_GRANTED", null, safeApprover, auditDetails);
                }

                log.info("Four-Eyes approval [{}] GRANTED & EXECUTED by [{}] (requested by [{}]) for [{} {}]",
                        approvalId, safeApprover, entity.getRequestedBy(), entity.getActionType(), entity.getTargetId());

                return new ApprovalAttemptOutcome(GovernanceApprovalDto.from(saved), false, null);
            });
        } catch (ActionExecutionFailureException aefe) {
            // T1 has already rolled back and released the FOR UPDATE lock before recording FAILED state
            persistFailedInNewTx(approvalId, safeApprover, aefe.original.getReason());
            throw aefe.original;
        }

        if (outcome != null && outcome.expired()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Approval request expired at " + outcome.expiredAt()
            );
        }

        return outcome != null ? outcome.executedDto() : null;
    }

    public GovernanceApprovalDto reject(UUID approvalId, String deciderPrincipal, String reason) {
        String safeDecider = (deciderPrincipal != null && !deciderPrincipal.isBlank())
                ? deciderPrincipal.trim()
                : "unknown-operator";
        String safeReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Rejected during governance review";

        ApprovalAttemptOutcome outcome = transactionTemplate.execute(tx -> {
            GovernanceApprovalRequest entity = approvalRepository.findByIdForUpdate(approvalId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval request not found: " + approvalId));

            if (entity.getStatus() != ApprovalStatus.PENDING_APPROVAL) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Approval request is already finalized with status: " + entity.getStatus()
                );
            }

            Instant now = Instant.now();
            if (entity.isExpiredAt(now)) {
                entity.setStatus(ApprovalStatus.EXPIRED);
                entity.setDecidedAt(now);
                entity.setDecisionReason("Approval SLA window elapsed before review");
                approvalRepository.save(entity);
                return new ApprovalAttemptOutcome(null, true, entity.getExpiresAt());
            }

            entity.setStatus(ApprovalStatus.REJECTED);
            entity.setApprovedBy(safeDecider);
            entity.setDecisionReason(safeReason);
            entity.setDecidedAt(now);
            GovernanceApprovalRequest saved = approvalRepository.save(entity);

            Map<String, Object> auditDetails = new HashMap<>();
            auditDetails.put("approvalId", approvalId.toString());
            auditDetails.put("actionType", entity.getActionType().name());
            auditDetails.put("targetId", entity.getTargetId());
            auditDetails.put("requestedBy", entity.getRequestedBy());
            auditDetails.put("rejectedBy", safeDecider);
            auditDetails.put("reason", safeReason);
            auditLogger.logEvent("APPROVAL_REJECTED", safeDecider, entity.getTargetId(), auditDetails);

            if (eventBroadcaster != null) {
                eventBroadcaster.broadcast("APPROVAL_REJECTED", null, safeDecider, auditDetails);
            }

            return new ApprovalAttemptOutcome(GovernanceApprovalDto.from(saved), false, null);
        });

        if (outcome != null && outcome.expired()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Approval request already expired at " + outcome.expiredAt()
            );
        }

        return outcome != null ? outcome.executedDto() : null;
    }

    private PendingApprovalSubmissionDto createPendingRequest(
            GovernanceActionType actionType,
            String targetId,
            String payloadJson,
            String justification,
            String requester
    ) {
        Instant expiresAt = Instant.now().plus(Math.max(1, expirationMinutes), ChronoUnit.MINUTES);
        GovernanceApprovalRequest req = new GovernanceApprovalRequest(
                UUID.randomUUID(),
                actionType,
                targetId,
                payloadJson,
                justification,
                requester,
                expiresAt
        );

        GovernanceApprovalRequest saved = transactionTemplate.execute(tx -> approvalRepository.save(req));
        UUID approvalId = saved.getApprovalId();

        Map<String, Object> auditDetails = new HashMap<>();
        auditDetails.put("approvalId", approvalId.toString());
        auditDetails.put("actionType", actionType.name());
        auditDetails.put("targetId", targetId);
        auditDetails.put("requestedBy", requester);
        auditDetails.put("justification", justification);
        auditDetails.put("expiresAt", expiresAt.toString());
        auditLogger.logEvent("APPROVAL_REQUESTED", requester, targetId, auditDetails);

        if (eventBroadcaster != null) {
            eventBroadcaster.broadcast("APPROVAL_REQUESTED", null, requester, auditDetails);
        }

        log.info("Queued Four-Eyes approval request [id={}, action={}, target={}] initiated by [{}]",
                approvalId, actionType, targetId, requester);

        return new PendingApprovalSubmissionDto(
                true,
                approvalId,
                actionType.name(),
                targetId,
                ApprovalStatus.PENDING_APPROVAL.name(),
                requester,
                expiresAt,
                "Action queued under Four-Eyes Dual-Control governance; awaiting second-admin approval"
        );
    }

    private Object dispatchAction(GovernanceApprovalRequest request, String approver) throws Exception {
        // Exhaustive Java 21 switch over GovernanceActionType (Constitutional Principle III)
        return switch (request.getActionType()) {
            case SAGA_FORCE_COMPENSATE, SAGA_FORCE_RETRY -> {
                OperatorInterventionRequest interventionReq = objectMapper.readValue(
                        request.getPayloadJson(),
                        OperatorInterventionRequest.class
                );
                yield interventionService.intervene(UUID.fromString(request.getTargetId()), interventionReq);
            }
            case RETENTION_PURGE -> {
                RetentionTriggerRequest retentionReq = objectMapper.readValue(
                        request.getPayloadJson(),
                        RetentionTriggerRequest.class
                );
                yield retentionService.pruneExpiredRecords(
                        retentionReq.retentionDays(),
                        retentionReq.batchSize(),
                        request.getRequestedBy() + " + " + approver,
                        retentionReq.justification()
                );
            }
            case TENANT_QUOTA_OVERRIDE -> {
                UpdateTenantQuotaRequest quotaReq = objectMapper.readValue(
                        request.getPayloadJson(),
                        UpdateTenantQuotaRequest.class
                );
                yield tenantQuotaService.upsertQuota(
                        request.getTargetId(),
                        quotaReq,
                        request.getRequestedBy() + " + " + approver
                );
            }
        };
    }

    private void persistFailedInNewTx(UUID approvalId, String approver, String error) {
        requiresNewTransactionTemplate.executeWithoutResult(tx ->
                approvalRepository.findById(approvalId).ifPresent(item -> {
                    if (item.getStatus() == ApprovalStatus.PENDING_APPROVAL) {
                        item.setStatus(ApprovalStatus.FAILED);
                        item.setApprovedBy(approver);
                        item.setDecidedAt(Instant.now());
                        item.setDecisionReason(truncate(error, 500));
                        approvalRepository.save(item);
                    }
                })
        );
    }

    private String resolveInitiator(String principalId, String fallbackOperatorId) {
        if (principalId != null && !principalId.isBlank() && !"anonymous".equalsIgnoreCase(principalId)) {
            return principalId.trim();
        }
        if (fallbackOperatorId != null && !fallbackOperatorId.isBlank()) {
            return fallbackOperatorId.trim();
        }
        return "operator";
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return "Unknown error";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static final class ActionExecutionFailureException extends RuntimeException {
        final ResponseStatusException original;

        ActionExecutionFailureException(ResponseStatusException original) {
            super(original);
            this.original = original;
        }
    }
}
