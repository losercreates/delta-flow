package io.deltaflow.governance.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.deltaflow.cluster.service.ClusterLeaderElectionService;
import io.deltaflow.common.audit.AuditLogger;
import io.deltaflow.dashboard.service.DashboardEventBroadcaster;
import io.deltaflow.governance.domain.ReplaySchedulerState;
import io.deltaflow.governance.dto.ReplayCycleResultDto;
import io.deltaflow.governance.dto.ReplaySchedulerStatusDto;
import io.deltaflow.governance.repository.ReplaySchedulerStateRepository;
import io.deltaflow.outbox.domain.OutboxEvent;
import io.deltaflow.outbox.domain.OutboxStatus;
import io.deltaflow.outbox.repository.OutboxEventRepository;
import io.deltaflow.outbox.service.DomainEventPublisher;
import io.deltaflow.saga.domain.SagaInstance;
import io.deltaflow.saga.domain.WebhookIngressRecord;
import io.deltaflow.saga.exception.SagaCompensatedException;
import io.deltaflow.saga.repository.SagaInstanceRepository;
import io.deltaflow.saga.repository.WebhookIngressRepository;
import io.deltaflow.saga.service.SagaCoordinator;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Leader-coordinated Automated Dead-Letter & Webhook Retry Scheduler.
 * Executes bounded exponential backoff with randomized jitter on transient DEAD_LETTER
 * outbox events and FAILED webhook callbacks while respecting Resilience4j circuit breakers
 * and cluster-shared operator pause controls.
 */
@Service
public class AutomatedDeadLetterReplayScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutomatedDeadLetterReplayScheduler.class);

    private final OutboxEventRepository outboxEventRepository;
    private final WebhookIngressRepository webhookIngressRepository;
    private final SagaInstanceRepository sagaInstanceRepository;
    private final ReplaySchedulerStateRepository stateRepository;
    private final DomainEventPublisher domainEventPublisher;
    private final SagaCoordinator sagaCoordinator;
    private final AuditLogger auditLogger;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    private ClusterLeaderElectionService leaderElectionService;
    private CircuitBreakerRegistry circuitBreakerRegistry;
    private DashboardEventBroadcaster eventBroadcaster;

    @Value("${deltaflow.replay-scheduler.enabled:true}")
    private boolean enabled;

    @Value("${deltaflow.replay-scheduler.base-backoff-ms:5000}")
    private long baseBackoffMs;

    @Value("${deltaflow.replay-scheduler.max-backoff-ms:300000}")
    private long maxBackoffMs;

    @Value("${deltaflow.replay-scheduler.max-attempts:3}")
    private int maxAttempts;

    @Value("${deltaflow.replay-scheduler.jitter-ratio:0.2}")
    private double jitterRatio;

    @Value("${deltaflow.replay-scheduler.batch-size:25}")
    private int batchSize;

    @Autowired
    public AutomatedDeadLetterReplayScheduler(
            OutboxEventRepository outboxEventRepository,
            WebhookIngressRepository webhookIngressRepository,
            SagaInstanceRepository sagaInstanceRepository,
            ReplaySchedulerStateRepository stateRepository,
            DomainEventPublisher domainEventPublisher,
            SagaCoordinator sagaCoordinator,
            AuditLogger auditLogger,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.webhookIngressRepository = webhookIngressRepository;
        this.sagaInstanceRepository = sagaInstanceRepository;
        this.stateRepository = stateRepository;
        this.domainEventPublisher = domainEventPublisher;
        this.sagaCoordinator = sagaCoordinator;
        this.auditLogger = auditLogger;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Autowired(required = false)
    public void setLeaderElectionService(ClusterLeaderElectionService leaderElectionService) {
        this.leaderElectionService = leaderElectionService;
    }

    @Autowired(required = false)
    public void setCircuitBreakerRegistry(CircuitBreakerRegistry circuitBreakerRegistry) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    @Autowired(required = false)
    public void setEventBroadcaster(DashboardEventBroadcaster eventBroadcaster) {
        this.eventBroadcaster = eventBroadcaster;
    }

    @Scheduled(fixedDelayString = "${deltaflow.replay-scheduler.poll-interval-ms:15000}")
    public void scheduledReplayPoll() {
        if (!enabled) {
            return;
        }
        if (leaderElectionService != null && !leaderElectionService.isLeader()) {
            log.debug("Standby node skipping automated DLQ replay cycle");
            return;
        }
        runReplayCycle();
    }

    public ReplayCycleResultDto runReplayCycle() {
        Instant cycleNow = Instant.now();

        ReplaySchedulerState state = getOrInitializeState();
        if (state.isPaused()) {
            String reason = "PAUSED: " + (state.getPauseReason() != null ? state.getPauseReason() : "Paused by operator");
            return new ReplayCycleResultDto(0, 0, 0, reason, cycleNow);
        }

        Optional<String> openBreakers = detectOpenCircuitBreakers();
        if (openBreakers.isPresent()) {
            String reason = "CIRCUIT_BREAKER_OPEN: " + openBreakers.get();
            log.warn("Deferring automated DLQ replay cycle due to open circuit breaker(s): {}", openBreakers.get());
            return new ReplayCycleResultDto(0, 0, 0, reason, cycleNow);
        }

        int outboxReplayed = 0;
        int webhookReplayed = 0;
        int exhaustedCount = 0;

        // 1. Replay eligible DEAD_LETTER outbox events
        List<OutboxEvent> dueOutbox = claimDueOutboxEvents(cycleNow);
        for (OutboxEvent event : dueOutbox) {
            try {
                domainEventPublisher.publish(event);
                markOutboxReplayed(event.getEventId());
                outboxReplayed++;
            } catch (Exception ex) {
                boolean exhausted = recordOutboxRetryFailure(event.getEventId(), ex.getMessage());
                if (exhausted) {
                    exhaustedCount++;
                }
            }
        }

        // 2. Replay eligible FAILED webhook deliveries
        List<WebhookIngressRecord> dueWebhooks = claimDueFailedWebhooks(cycleNow);
        for (WebhookIngressRecord webhook : dueWebhooks) {
            WebhookAttemptOutcome outcome = attemptWebhookReplay(webhook);
            if (outcome == WebhookAttemptOutcome.REPLAYED) {
                webhookReplayed++;
            } else if (outcome == WebhookAttemptOutcome.EXHAUSTED) {
                exhaustedCount++;
            }
        }

        final int totalReplayedDelta = outboxReplayed + webhookReplayed;
        final int exhaustedDelta = exhaustedCount;
        transactionTemplate.executeWithoutResult(tx -> {
            ReplaySchedulerState s = loadOrCreateStateInTx();
            s.setTotalAutoReplayed(s.getTotalAutoReplayed() + totalReplayedDelta);
            s.setTotalExhausted(s.getTotalExhausted() + exhaustedDelta);
            s.setLastRunAt(cycleNow);
            s.setUpdatedAt(Instant.now());
            stateRepository.save(s);
        });

        return new ReplayCycleResultDto(outboxReplayed, webhookReplayed, exhaustedCount, null, cycleNow);
    }

    public ReplaySchedulerStatusDto getStatus() {
        return transactionTemplate.execute(tx -> {
            ReplaySchedulerState s = loadOrCreateStateInTx();
            long eligibleOutbox = outboxEventRepository.countByStatusAndAutoRetryExhaustedFalse(OutboxStatus.DEAD_LETTER.name());
            long eligibleWebhooks = webhookIngressRepository.countByStatusAndPayloadJsonIsNotNullAndAutoRetryExhaustedFalse("FAILED");
            boolean isLeader = leaderElectionService == null || leaderElectionService.isLeader();

            return new ReplaySchedulerStatusDto(
                    s.getSchedulerId(),
                    enabled,
                    s.isPaused(),
                    isLeader,
                    s.getPausedBy(),
                    s.getPauseReason(),
                    s.getPausedAt(),
                    maxAttempts,
                    baseBackoffMs,
                    maxBackoffMs,
                    eligibleOutbox,
                    eligibleWebhooks,
                    s.getTotalAutoReplayed(),
                    s.getTotalExhausted(),
                    s.getLastRunAt()
            );
        });
    }

    public ReplaySchedulerStatusDto pause(String operator, String reason) {
        String safeOp = (operator != null && !operator.isBlank()) ? operator.trim() : "admin";
        String safeReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Paused manually by operator";

        transactionTemplate.executeWithoutResult(tx -> {
            ReplaySchedulerState s = loadOrCreateStateInTx();
            s.setPaused(true);
            s.setPausedBy(safeOp);
            s.setPauseReason(safeReason);
            s.setPausedAt(Instant.now());
            s.setUpdatedAt(Instant.now());
            stateRepository.save(s);
        });

        auditLogger.logEvent("REPLAY_SCHEDULER_PAUSED", safeOp, ReplaySchedulerState.DEFAULT_SCHEDULER_ID, Map.of(
                "pausedBy", safeOp,
                "reason", safeReason
        ));
        return getStatus();
    }

    public ReplaySchedulerStatusDto resume(String operator) {
        String safeOp = (operator != null && !operator.isBlank()) ? operator.trim() : "admin";

        transactionTemplate.executeWithoutResult(tx -> {
            ReplaySchedulerState s = loadOrCreateStateInTx();
            s.setPaused(false);
            s.setPausedBy(null);
            s.setPauseReason(null);
            s.setPausedAt(null);
            s.setUpdatedAt(Instant.now());
            stateRepository.save(s);
        });

        auditLogger.logEvent("REPLAY_SCHEDULER_RESUMED", safeOp, ReplaySchedulerState.DEFAULT_SCHEDULER_ID, Map.of(
                "resumedBy", safeOp
        ));
        return getStatus();
    }

    public long computeBackoffDelayMs(int retryAttemptNumber) {
        long exponential = baseBackoffMs * (1L << Math.min(20, Math.max(0, retryAttemptNumber)));
        long capped = Math.min(Math.max(1L, maxBackoffMs), exponential);
        if (jitterRatio <= 0.0) {
            return capped;
        }
        double offset = ThreadLocalRandom.current().nextDouble(-jitterRatio, jitterRatio);
        return Math.max(1L, Math.round(capped * (1.0 + offset)));
    }

    private enum WebhookAttemptOutcome { REPLAYED, SCHEDULED_RETRY, EXHAUSTED }

    private List<OutboxEvent> claimDueOutboxEvents(Instant now) {
        return transactionTemplate.execute(tx -> {
            List<OutboxEvent> due = outboxEventRepository.findDueDeadLettersForUpdate(now, PageRequest.of(0, Math.max(1, batchSize)));
            Instant claimWindow = now.plusSeconds(30);
            for (OutboxEvent ev : due) {
                // Short claim lease prevents redundant pickup if another sweep overlaps
                ev.setNextAutoRetryAt(claimWindow);
                outboxEventRepository.save(ev);
            }
            return due;
        });
    }

    private void markOutboxReplayed(UUID eventId) {
        transactionTemplate.executeWithoutResult(tx ->
                outboxEventRepository.findById(eventId).ifPresent(ev -> {
                    ev.setStatus(OutboxStatus.PUBLISHED.name());
                    ev.setPublishedAt(Instant.now());
                    ev.setAutoRetryCount(ev.getAutoRetryCount() + 1);
                    ev.setNextAutoRetryAt(null);
                    outboxEventRepository.save(ev);

                    Map<String, Object> details = Map.of(
                            "eventId", ev.getEventId().toString(),
                            "eventType", ev.getEventType(),
                            "autoRetryCount", ev.getAutoRetryCount()
                    );
                    auditLogger.logEvent("OUTBOX_AUTO_REPLAYED", "scheduler", ev.getAggregateId(), details);
                    if (eventBroadcaster != null) {
                        eventBroadcaster.broadcast("OUTBOX_REPLAYED", null, "scheduler", details);
                    }
                })
        );
    }

    private boolean recordOutboxRetryFailure(UUID eventId, String errorMsg) {
        String safeErr = errorMsg != null ? errorMsg : "Outbox replay failure";
        return Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
            Optional<OutboxEvent> opt = outboxEventRepository.findById(eventId);
            if (opt.isEmpty()) {
                return false;
            }
            OutboxEvent ev = opt.get();
            int nextCount = ev.getAutoRetryCount() + 1;
            ev.setAutoRetryCount(nextCount);
            ev.setErrorDetails(safeErr);

            if (nextCount >= maxAttempts) {
                ev.setAutoRetryExhausted(true);
                ev.setNextAutoRetryAt(null);
                outboxEventRepository.save(ev);

                auditLogger.logEvent("OUTBOX_AUTO_REPLAY_EXHAUSTED", "scheduler", ev.getAggregateId(), Map.of(
                        "eventId", ev.getEventId().toString(),
                        "autoRetryCount", nextCount,
                        "error", safeErr
                ));
                return true;
            } else {
                long delayMs = computeBackoffDelayMs(nextCount - 1);
                Instant nextAt = Instant.now().plusMillis(delayMs);
                ev.setNextAutoRetryAt(nextAt);
                outboxEventRepository.save(ev);

                auditLogger.logEvent("OUTBOX_AUTO_RETRY_SCHEDULED", "scheduler", ev.getAggregateId(), Map.of(
                        "eventId", ev.getEventId().toString(),
                        "autoRetryCount", nextCount,
                        "nextRetryAt", nextAt.toString(),
                        "delayMs", delayMs
                ));
                return false;
            }
        }));
    }

    private List<WebhookIngressRecord> claimDueFailedWebhooks(Instant now) {
        return transactionTemplate.execute(tx -> {
            List<WebhookIngressRecord> due = webhookIngressRepository.findDueFailedWebhooksForUpdate(
                    now, PageRequest.of(0, Math.max(1, batchSize))
            );
            Instant claimWindow = now.plusSeconds(30);
            for (WebhookIngressRecord w : due) {
                w.setNextAutoRetryAt(claimWindow);
                webhookIngressRepository.save(w);
            }
            return due;
        });
    }

    private WebhookAttemptOutcome attemptWebhookReplay(WebhookIngressRecord webhook) {
        // Verify saga is still SUSPENDED before attempting delivery to avoid zombie resurrection
        Optional<SagaInstance> sagaOpt = sagaInstanceRepository.findById(webhook.getSagaId());
        if (sagaOpt.isEmpty() || !"SUSPENDED".equals(sagaOpt.get().getStatus())) {
            String reason = sagaOpt.map(s -> "Target saga in terminal/non-suspended status: " + s.getStatus())
                    .orElse("Target saga not found");
            markWebhookZombieRejected(webhook.getId(), reason);
            return WebhookAttemptOutcome.EXHAUSTED;
        }

        try {
            Object parsedPayload = parsePayload(webhook.getPayloadJson());
            sagaCoordinator.resumeSaga(webhook.getSagaId(), webhook.getTenantId(), webhook.getEventName(), parsedPayload);

            transactionTemplate.executeWithoutResult(tx ->
                    webhookIngressRepository.findById(webhook.getId()).ifPresent(w -> {
                        w.setStatus("COMPLETED");
                        w.setAutoRetryCount(w.getAutoRetryCount() + 1);
                        w.setNextAutoRetryAt(null);
                        w.setErrorMessage(null);
                        webhookIngressRepository.save(w);
                    })
            );

            auditLogger.logEvent("WEBHOOK_AUTO_REPLAYED", webhook.getTenantId(), webhook.getIdempotencyKey(), Map.of(
                    "webhookId", webhook.getId().toString(),
                    "sagaId", webhook.getSagaId().toString(),
                    "eventName", webhook.getEventName()
            ));
            return WebhookAttemptOutcome.REPLAYED;
        } catch (SagaCompensatedException e) {
            markWebhookZombieRejected(webhook.getId(), "Saga compensated during replay: " + e.getMessage());
            return WebhookAttemptOutcome.EXHAUSTED;
        } catch (Exception ex) {
            boolean exhausted = recordWebhookRetryFailure(webhook.getId(), ex.getMessage());
            return exhausted ? WebhookAttemptOutcome.EXHAUSTED : WebhookAttemptOutcome.SCHEDULED_RETRY;
        }
    }

    private void markWebhookZombieRejected(UUID webhookId, String reason) {
        transactionTemplate.executeWithoutResult(tx ->
                webhookIngressRepository.findById(webhookId).ifPresent(w -> {
                    w.setStatus("REJECTED_ZOMBIE");
                    w.setAutoRetryExhausted(true);
                    w.setNextAutoRetryAt(null);
                    w.setErrorMessage(reason);
                    webhookIngressRepository.save(w);
                })
        );
    }

    private boolean recordWebhookRetryFailure(UUID webhookId, String errorMsg) {
        String safeErr = errorMsg != null ? errorMsg : "Webhook replay failed";
        return Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
            Optional<WebhookIngressRecord> opt = webhookIngressRepository.findById(webhookId);
            if (opt.isEmpty()) {
                return false;
            }
            WebhookIngressRecord w = opt.get();
            int nextCount = w.getAutoRetryCount() + 1;
            w.setAutoRetryCount(nextCount);
            w.setErrorMessage(safeErr);

            if (nextCount >= maxAttempts) {
                w.setAutoRetryExhausted(true);
                w.setNextAutoRetryAt(null);
                webhookIngressRepository.save(w);
                auditLogger.logEvent("WEBHOOK_AUTO_REPLAY_EXHAUSTED", w.getTenantId(), w.getIdempotencyKey(), Map.of(
                        "webhookId", w.getId().toString(),
                        "sagaId", w.getSagaId().toString(),
                        "autoRetryCount", nextCount
                ));
                return true;
            } else {
                long delayMs = computeBackoffDelayMs(nextCount - 1);
                w.setNextAutoRetryAt(Instant.now().plusMillis(delayMs));
                webhookIngressRepository.save(w);
                return false;
            }
        }));
    }

    private Optional<String> detectOpenCircuitBreakers() {
        if (circuitBreakerRegistry == null) {
            return Optional.empty();
        }
        List<String> openNames = circuitBreakerRegistry.getAllCircuitBreakers().stream()
                .filter(cb -> cb.getState() == CircuitBreaker.State.OPEN || cb.getState() == CircuitBreaker.State.FORCED_OPEN)
                .map(CircuitBreaker::getName)
                .toList();
        return openNames.isEmpty() ? Optional.empty() : Optional.of(String.join(", ", openNames));
    }

    private ReplaySchedulerState getOrInitializeState() {
        return transactionTemplate.execute(tx -> loadOrCreateStateInTx());
    }

    private ReplaySchedulerState loadOrCreateStateInTx() {
        return stateRepository.findById(ReplaySchedulerState.DEFAULT_SCHEDULER_ID)
                .orElseGet(() -> stateRepository.save(new ReplaySchedulerState(ReplaySchedulerState.DEFAULT_SCHEDULER_ID)));
    }

    private Object parsePayload(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return Map.of("rawBody", json);
        }
    }
}
