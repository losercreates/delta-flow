package io.deltaflow.governance;

import io.deltaflow.AbstractIntegrationTest;
import io.deltaflow.audit.service.AuditLogStore;
import io.deltaflow.governance.dto.ReplayCycleResultDto;
import io.deltaflow.governance.dto.ReplaySchedulerPauseRequest;
import io.deltaflow.governance.dto.ReplaySchedulerStatusDto;
import io.deltaflow.governance.service.AutomatedDeadLetterReplayScheduler;
import io.deltaflow.outbox.domain.OutboxEvent;
import io.deltaflow.outbox.domain.OutboxStatus;
import io.deltaflow.outbox.repository.OutboxEventRepository;
import io.deltaflow.outbox.service.DomainEventPublisher;
import io.deltaflow.saga.builder.SagaBuilder;
import io.deltaflow.saga.builder.SagaDefinition;
import io.deltaflow.saga.domain.SagaInstance;
import io.deltaflow.saga.domain.WebhookIngressRecord;
import io.deltaflow.saga.exception.SagaSuspendedException;
import io.deltaflow.saga.repository.SagaInstanceRepository;
import io.deltaflow.saga.repository.WebhookIngressRepository;
import io.deltaflow.saga.service.SagaCoordinator;
import io.deltaflow.security.dto.AuthLoginRequest;
import io.deltaflow.security.dto.AuthLoginResponse;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Automated Dead-Letter & Webhook Replay Scheduler Integration Test")
@TestPropertySource(properties = {
        "deltaflow.security.enforce-auth=true",
        "deltaflow.security.rate-limit.enabled=false",
        "deltaflow.replay-scheduler.enabled=true",
        "deltaflow.replay-scheduler.base-backoff-ms=20",
        "deltaflow.replay-scheduler.max-backoff-ms=200",
        "deltaflow.replay-scheduler.max-attempts=3",
        "deltaflow.replay-scheduler.jitter-ratio=0.1",
        "deltaflow.replay-scheduler.poll-interval-ms=60000"
})
class AutomatedDlqReplaySchedulerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private WebhookIngressRepository webhookIngressRepository;

    @Autowired
    private SagaInstanceRepository sagaInstanceRepository;

    @Autowired
    private SagaCoordinator sagaCoordinator;

    @Autowired
    private DomainEventPublisher domainEventPublisher;

    @Autowired
    private AutomatedDeadLetterReplayScheduler replayScheduler;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private AuditLogStore auditLogStore;

    private String adminToken;

    @BeforeEach
    void setupState() {
        if (domainEventPublisher instanceof DomainEventPublisher.DefaultDomainEventPublisher defPub) {
            defPub.clear();
        }
        AuthLoginRequest loginReq = new AuthLoginRequest("admin", "password123", "default");
        ResponseEntity<AuthLoginResponse> res = restTemplate.postForEntity("/api/v1/auth/login", loginReq, AuthLoginResponse.class);
        adminToken = res.getBody().token();
        replayScheduler.resume("setup");
    }

    private HttpHeaders adminHeaders() {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(adminToken);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    @Test
    @DisplayName("Should automatically replay transient DEAD_LETTER outbox events and record audit trail")
    void shouldReplayTransientDeadLetterOutboxEvent() {
        UUID eventId = UUID.randomUUID();
        OutboxEvent deadEvent = new OutboxEvent(
                eventId,
                "SAGA_INSTANCE",
                UUID.randomUUID().toString(),
                "PAYMENT_CLEARED",
                "{\"amount\":150.00}"
        );
        deadEvent.markDeadLetter("Simulated transient broker timeout");
        outboxEventRepository.save(deadEvent);

        ResponseEntity<ReplayCycleResultDto> runRes = restTemplate.exchange(
                "/api/v1/governance/dlq-scheduler/run-now",
                HttpMethod.POST,
                new HttpEntity<>(adminHeaders()),
                ReplayCycleResultDto.class
        );
        assertThat(runRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runRes.getBody()).isNotNull();
        assertThat(runRes.getBody().outboxReplayed()).isGreaterThanOrEqualTo(1);

        OutboxEvent updated = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(OutboxStatus.PUBLISHED.name());
        assertThat(updated.getPublishedAt()).isNotNull();
        assertThat(updated.getAutoRetryCount()).isEqualTo(1);

        assertThat(auditLogStore.getAll().stream()
                .anyMatch(e -> "OUTBOX_AUTO_REPLAYED".equals(e.eventType())
                        && e.rawPayload() != null && e.rawPayload().contains(eventId.toString())))
                .isTrue();
    }

    @Test
    @DisplayName("Should recover failed webhook delivery via automated replay when target saga is SUSPENDED")
    void shouldRecoverFailedWebhookDeliveryForSuspendedSaga() {
        UUID sagaId = UUID.randomUUID();
        String tenantId = "tenant-auto-webhook";
        AtomicBoolean failFirstResumeAttempt = new AtomicBoolean(true);

        SagaDefinition<Map<String, Object>, String> sagaDef = SagaBuilder.<Map<String, Object>, String>named("auto-webhook-recovery-saga")
                .step("reserve-funds")
                .action((ctx, input) -> Map.of("reserved", true))
                .compensate((ctx, input) -> {})
                .asyncWait("await-clearing", "clearing-settled", Duration.ofMinutes(10))
                .step("finalize-clearing")
                .action((ctx, input) -> {
                    if (failFirstResumeAttempt.compareAndSet(true, false)) {
                        throw new RuntimeException("Downstream clearing gateway timeout");
                    }
                    return Map.of("finalized", true);
                })
                .onCompletion((ctx, input) -> "SETTLED")
                .build();
        sagaCoordinator.registerDefinition(sagaDef);

        assertThatThrownBy(() -> sagaCoordinator.executeSaga(
                sagaDef, sagaId, tenantId, "auto-wh-" + sagaId, Map.of("amount", 400)
        )).isInstanceOf(SagaSuspendedException.class);

        // Deliver a webhook that triggers transient downstream failure -> stored as FAILED with payloadJson
        UUID webhookId = UUID.randomUUID();
        WebhookIngressRecord failedWebhook = new WebhookIngressRecord(
                webhookId,
                sagaId,
                tenantId,
                "clearing-settled",
                "wh-key-" + webhookId,
                "abc123hash",
                true,
                "FAILED",
                "Downstream clearing gateway timeout"
        );
        failedWebhook.setPayloadJson("{\"clearingRef\":\"CLR-998\"}");
        webhookIngressRepository.save(failedWebhook);

        // Toggle failFirstResumeAttempt to healthy state -> automated scheduler resumes and completes saga
        failFirstResumeAttempt.set(false);

        ResponseEntity<ReplayCycleResultDto> runRes = restTemplate.exchange(
                "/api/v1/governance/dlq-scheduler/run-now",
                HttpMethod.POST,
                new HttpEntity<>(adminHeaders()),
                ReplayCycleResultDto.class
        );
        assertThat(runRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runRes.getBody().webhookReplayed()).isGreaterThanOrEqualTo(1);

        WebhookIngressRecord recoveredWebhook = webhookIngressRepository.findById(webhookId).orElseThrow();
        assertThat(recoveredWebhook.getStatus()).isEqualTo("COMPLETED");
        assertThat(recoveredWebhook.getAutoRetryCount()).isEqualTo(1);

        SagaInstance settledSaga = sagaInstanceRepository.findById(sagaId).orElseThrow();
        assertThat(settledSaga.getStatus()).isEqualTo("COMPLETED");

        assertThat(auditLogStore.getAll().stream()
                .anyMatch(e -> "WEBHOOK_AUTO_REPLAYED".equals(e.eventType())
                        && e.rawPayload() != null && e.rawPayload().contains(webhookId.toString())))
                .isTrue();
    }

    @Test
    @DisplayName("Should pause/resume automated scheduling, defer on OPEN circuit breakers, and mark exhausted poison pills")
    void shouldPauseResumeDeferOnCircuitBreakerAndExhaustPoisonPills() throws InterruptedException {
        UUID poisonId = UUID.randomUUID();
        OutboxEvent poison = new OutboxEvent(
                poisonId,
                "SAGA_INSTANCE",
                UUID.randomUUID().toString(),
                "POISON_EVENT",
                "{\"corrupt\":true}"
        );
        poison.markDeadLetter("Initial failure");
        outboxEventRepository.save(poison);

        try {
            if (domainEventPublisher instanceof DomainEventPublisher.DefaultDomainEventPublisher defPub) {
                defPub.setInterceptor(ev -> {
                    if (poisonId.equals(ev.getEventId())) {
                        throw new RuntimeException("Persistent schema error");
                    }
                });
            }

            // 1. Pause scheduler via API -> status reflects paused=true and run skips processing
            ResponseEntity<ReplaySchedulerStatusDto> pauseRes = restTemplate.exchange(
                    "/api/v1/governance/dlq-scheduler/pause",
                    HttpMethod.POST,
                    new HttpEntity<>(new ReplaySchedulerPauseRequest("Investigating poison pills"), adminHeaders()),
                    ReplaySchedulerStatusDto.class
            );
            assertThat(pauseRes.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(pauseRes.getBody().paused()).isTrue();

            ReplayCycleResultDto pausedCycle = replayScheduler.runReplayCycle();
            assertThat(pausedCycle.deferredReason()).contains("PAUSED");
            assertThat(outboxEventRepository.findById(poisonId).orElseThrow().getAutoRetryCount()).isZero();

            // 2. Resume scheduler and test OPEN circuit breaker deferral
            ResponseEntity<ReplaySchedulerStatusDto> resumeRes = restTemplate.exchange(
                    "/api/v1/governance/dlq-scheduler/resume",
                    HttpMethod.POST,
                    new HttpEntity<>(adminHeaders()),
                    ReplaySchedulerStatusDto.class
            );
            assertThat(resumeRes.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(resumeRes.getBody().paused()).isFalse();

            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("outboxPublisher");
            cb.transitionToOpenState();
            try {
                ReplayCycleResultDto cbCycle = replayScheduler.runReplayCycle();
                assertThat(cbCycle.deferredReason()).contains("CIRCUIT_BREAKER_OPEN");
                assertThat(outboxEventRepository.findById(poisonId).orElseThrow().getAutoRetryCount()).isZero();
            } finally {
                cb.reset();
            }

            // 3. Execute 3 retry cycles past tiny test backoff until maxAttempts (3) exhausts poison pill
            for (int attempt = 1; attempt <= 3; attempt++) {
                Thread.sleep(60);
                replayScheduler.runReplayCycle();
            }

            OutboxEvent exhausted = outboxEventRepository.findById(poisonId).orElseThrow();
            assertThat(exhausted.getAutoRetryCount()).isEqualTo(3);
            assertThat(exhausted.isAutoRetryExhausted()).isTrue();
            assertThat(exhausted.getStatus()).isEqualTo(OutboxStatus.DEAD_LETTER.name());

            assertThat(auditLogStore.getAll().stream()
                    .anyMatch(e -> "OUTBOX_AUTO_REPLAY_EXHAUSTED".equals(e.eventType())
                            && e.rawPayload() != null && e.rawPayload().contains(poisonId.toString())))
                    .isTrue();

            // 4. Subsequent cycle does NOT increment autoRetryCount past max
            Thread.sleep(60);
            replayScheduler.runReplayCycle();
            assertThat(outboxEventRepository.findById(poisonId).orElseThrow().getAutoRetryCount()).isEqualTo(3);
        } finally {
            if (domainEventPublisher instanceof DomainEventPublisher.DefaultDomainEventPublisher defPub) {
                defPub.clear();
            }
            // Cleanup poison pill so it doesn't interfere with other tests
            poison = outboxEventRepository.findById(poisonId).orElse(null);
            if (poison != null) {
                poison.setAutoRetryExhausted(true);
                poison.setStatus(OutboxStatus.PUBLISHED.name());
                outboxEventRepository.save(poison);
            }
        }
    }
}
