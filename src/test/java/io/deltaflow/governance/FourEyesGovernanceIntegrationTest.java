package io.deltaflow.governance;

import io.deltaflow.AbstractIntegrationTest;
import io.deltaflow.audit.service.AuditLogStore;
import io.deltaflow.cluster.domain.RetentionTriggerRequest;
import io.deltaflow.dashboard.dto.OperatorInterventionRequest;
import io.deltaflow.governance.domain.ApprovalStatus;
import io.deltaflow.governance.domain.GovernanceActionType;
import io.deltaflow.governance.domain.GovernanceApprovalRequest;
import io.deltaflow.governance.dto.ApprovalDecisionRequest;
import io.deltaflow.governance.dto.GovernanceApprovalDto;
import io.deltaflow.governance.dto.PendingApprovalSubmissionDto;
import io.deltaflow.governance.repository.GovernanceApprovalRepository;
import io.deltaflow.saga.domain.SagaInstance;
import io.deltaflow.saga.repository.SagaInstanceRepository;
import io.deltaflow.security.dto.AuthLoginRequest;
import io.deltaflow.security.dto.AuthLoginResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Four-Eyes (Dual-Control) Governance Integration Test")
@TestPropertySource(properties = {
        "deltaflow.security.enforce-auth=true",
        "deltaflow.security.rate-limit.enabled=false",
        "deltaflow.governance.four-eyes.enabled=true",
        "deltaflow.governance.four-eyes.expiration-minutes=60"
})
class FourEyesGovernanceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private SagaInstanceRepository sagaInstanceRepository;

    @Autowired
    private GovernanceApprovalRepository approvalRepository;

    @Autowired
    private AuditLogStore auditLogStore;

    private String loginAdmin(String username) {
        AuthLoginRequest req = new AuthLoginRequest(username, "password123", "default");
        ResponseEntity<AuthLoginResponse> res = restTemplate.postForEntity("/api/v1/auth/login", req, AuthLoginResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        return res.getBody().token();
    }

    private HttpHeaders bearerHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    @Test
    @DisplayName("Should queue critical saga override, block self-approval (403), and execute upon distinct second-admin approval")
    void shouldEnforceFourEyesOnSagaIntervention() {
        UUID sagaId = UUID.randomUUID();
        SagaInstance haltedSaga = new SagaInstance(sagaId, "default", "four-eyes-saga-" + sagaId, "TRANSFER", "{\"amount\":500}");
        haltedSaga.setStatus("SUSPENDED");
        sagaInstanceRepository.save(haltedSaga);

        String adminAliceToken = loginAdmin("admin");
        String adminBobToken = loginAdmin("admin2");

        // 1. Admin Alice submits FORCE_COMPENSATE -> intercepted into 202 PENDING_APPROVAL
        OperatorInterventionRequest interveneReq = new OperatorInterventionRequest(
                "FORCE_COMPENSATE", null, "admin", "Halted downstream settlement requiring manual compensation"
        );
        ResponseEntity<PendingApprovalSubmissionDto> submitRes = restTemplate.exchange(
                "/api/v1/dashboard/sagas/" + sagaId + "/intervene",
                HttpMethod.POST,
                new HttpEntity<>(interveneReq, bearerHeaders(adminAliceToken)),
                PendingApprovalSubmissionDto.class
        );
        assertThat(submitRes.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(submitRes.getBody()).isNotNull();
        assertThat(submitRes.getBody().pendingApproval()).isTrue();
        assertThat(submitRes.getBody().status()).isEqualTo("PENDING_APPROVAL");
        UUID approvalId = submitRes.getBody().approvalId();

        // Target saga MUST remain unchanged until second admin approves
        assertThat(sagaInstanceRepository.findById(sagaId).orElseThrow().getStatus()).isEqualTo("SUSPENDED");

        // 2. Self-approval by Admin Alice MUST be rejected (HTTP 403 Forbidden)
        ResponseEntity<String> selfApproveRes = restTemplate.exchange(
                "/api/v1/governance/approvals/" + approvalId + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(new ApprovalDecisionRequest("Trying to self-approve"), bearerHeaders(adminAliceToken)),
                String.class
        );
        assertThat(selfApproveRes.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(sagaInstanceRepository.findById(sagaId).orElseThrow().getStatus()).isEqualTo("SUSPENDED");

        // 3. Independent Admin Bob co-signs -> transitions to EXECUTED and settles saga to COMPENSATED
        ResponseEntity<GovernanceApprovalDto> coSignRes = restTemplate.exchange(
                "/api/v1/governance/approvals/" + approvalId + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(new ApprovalDecisionRequest("Verified reconciliation ledger, approved"), bearerHeaders(adminBobToken)),
                GovernanceApprovalDto.class
        );
        assertThat(coSignRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(coSignRes.getBody()).isNotNull();
        assertThat(coSignRes.getBody().status()).isEqualTo("EXECUTED");
        assertThat(coSignRes.getBody().requestedBy()).isEqualTo("admin");
        assertThat(coSignRes.getBody().approvedBy()).isEqualTo("admin2");

        // Target saga is now COMPENSATED
        assertThat(sagaInstanceRepository.findById(sagaId).orElseThrow().getStatus()).isEqualTo("COMPENSATED");

        // Verify full immutable audit trail emission
        assertThat(auditLogStore.getAll().stream().anyMatch(e -> "APPROVAL_REQUESTED".equals(e.eventType()))).isTrue();
        assertThat(auditLogStore.getAll().stream().anyMatch(e -> "APPROVAL_SELF_SIGN_REJECTED".equals(e.eventType()))).isTrue();
        assertThat(auditLogStore.getAll().stream().anyMatch(e -> "APPROVAL_GRANTED".equals(e.eventType()))).isTrue();
        assertThat(auditLogStore.getAll().stream().anyMatch(e -> "OPERATOR_INTERVENTION".equals(e.eventType()))).isTrue();
    }

    @Test
    @DisplayName("Should intercept bulk retention trigger and support explicit rejection")
    void shouldInterceptRetentionTriggerAndAllowRejection() {
        String adminAliceToken = loginAdmin("admin");
        String adminBobToken = loginAdmin("admin2");

        RetentionTriggerRequest triggerReq = new RetentionTriggerRequest(7, 10000, "admin", "Aggressive retention purge");
        ResponseEntity<PendingApprovalSubmissionDto> queuedRes = restTemplate.exchange(
                "/api/v1/cluster/retention/trigger",
                HttpMethod.POST,
                new HttpEntity<>(triggerReq, bearerHeaders(adminAliceToken)),
                PendingApprovalSubmissionDto.class
        );
        assertThat(queuedRes.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(queuedRes.getBody()).isNotNull();
        UUID approvalId = queuedRes.getBody().approvalId();

        // Admin Bob rejects the request
        ResponseEntity<GovernanceApprovalDto> rejectRes = restTemplate.exchange(
                "/api/v1/governance/approvals/" + approvalId + "/reject",
                HttpMethod.POST,
                new HttpEntity<>(new ApprovalDecisionRequest("Retention window below 30-day compliance floor"), bearerHeaders(adminBobToken)),
                GovernanceApprovalDto.class
        );
        assertThat(rejectRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rejectRes.getBody()).isNotNull();
        assertThat(rejectRes.getBody().status()).isEqualTo("REJECTED");
        assertThat(rejectRes.getBody().approvedBy()).isEqualTo("admin2");

        // Re-attempting approve on rejected item fails cleanly with 409 Conflict
        ResponseEntity<String> duplicateRes = restTemplate.exchange(
                "/api/v1/governance/approvals/" + approvalId + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(new ApprovalDecisionRequest("Late retry"), bearerHeaders(adminBobToken)),
                String.class
        );
        assertThat(duplicateRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Should mark expired pending requests as EXPIRED and reject approval with 409 Conflict")
    void shouldExpireOverdueApprovalRequests() {
        UUID expiredId = UUID.randomUUID();
        GovernanceApprovalRequest expired = new GovernanceApprovalRequest(
                expiredId,
                GovernanceActionType.RETENTION_PURGE,
                "retention-sweep",
                "{\"retentionDays\":30,\"batchSize\":500,\"operatorId\":\"admin\",\"justification\":\"SLA expiry test\"}",
                "SLA expiry verification",
                "admin",
                Instant.now().minusSeconds(30)
        );
        approvalRepository.save(expired);

        String adminBobToken = loginAdmin("admin2");
        ResponseEntity<String> approveRes = restTemplate.exchange(
                "/api/v1/governance/approvals/" + expiredId + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(new ApprovalDecisionRequest("Co-signing overdue request"), bearerHeaders(adminBobToken)),
                String.class
        );
        assertThat(approveRes.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(approvalRepository.findById(expiredId).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.EXPIRED);
    }

    @Test
    @DisplayName("Should enforce at-most-once execution under concurrent co-sign attempts from multiple admins")
    void shouldExecuteAtMostOnceUnderConcurrentApprovals() throws Exception {
        UUID sagaId = UUID.randomUUID();
        SagaInstance haltedSaga = new SagaInstance(sagaId, "default", "concurrent-co-sign-" + sagaId, "TRANSFER", "{\"amount\":999}");
        haltedSaga.setStatus("SUSPENDED");
        sagaInstanceRepository.save(haltedSaga);

        String adminAliceToken = loginAdmin("admin");
        String adminBobToken = loginAdmin("admin-bob");
        String adminCharlieToken = loginAdmin("admin-charlie");

        OperatorInterventionRequest interveneReq = new OperatorInterventionRequest(
                "FORCE_COMPENSATE", null, "admin", "Concurrent co-sign locking test"
        );
        ResponseEntity<PendingApprovalSubmissionDto> submitRes = restTemplate.exchange(
                "/api/v1/dashboard/sagas/" + sagaId + "/intervene",
                HttpMethod.POST,
                new HttpEntity<>(interveneReq, bearerHeaders(adminAliceToken)),
                PendingApprovalSubmissionDto.class
        );
        assertThat(submitRes.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        UUID approvalId = submitRes.getBody().approvalId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<HttpStatusCode> bobCall = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return restTemplate.exchange(
                    "/api/v1/governance/approvals/" + approvalId + "/approve",
                    HttpMethod.POST,
                    new HttpEntity<>(new ApprovalDecisionRequest("Bob co-sign"), bearerHeaders(adminBobToken)),
                    String.class
            ).getStatusCode();
        };

        Callable<HttpStatusCode> charlieCall = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return restTemplate.exchange(
                    "/api/v1/governance/approvals/" + approvalId + "/approve",
                    HttpMethod.POST,
                    new HttpEntity<>(new ApprovalDecisionRequest("Charlie co-sign"), bearerHeaders(adminCharlieToken)),
                    String.class
            ).getStatusCode();
        };

        Future<HttpStatusCode> f1 = pool.submit(bobCall);
        Future<HttpStatusCode> f2 = pool.submit(charlieCall);
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();

        List<HttpStatusCode> statuses = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
        pool.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(approvalRepository.findById(approvalId).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.EXECUTED);
    }
}
