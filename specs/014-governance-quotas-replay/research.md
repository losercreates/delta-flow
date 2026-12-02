# Research & Architectural Decisions: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Feature**: `014-governance-quotas-replay`  
**Date**: 2026-12-02  
**Status**: Completed  

---

## 1. Decision 1: Dynamic Multi-Tier Tenant Quotas & Real-Time Redis Synchronization

### Context
Currently, `TenantRateLimiterService` applies a uniform global burst threshold (`deltaflow.security.rate-limit.default-burst=200`) lazily cached in a local `ConcurrentHashMap<String, Boolean>` on each application instance. Enterprise deployments require tiered tenant SLAs (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`), live administrative overrides without service restarts, and cross-node propagation. Crucially, existing integration tests (such as `TenantRateLimitingIntegrationTest` setting `default-burst=5`) rely on unconfigured tenants falling back to configured application defaults.

### Decision
Implement a two-layer tenant quota architecture combining PostgreSQL durability (`tenant_quota_policies` via Flyway `V8__governance_quotas_dlq_scheduler.sql`) with Redis distributed enforcement:

1. **Tier Definitions (`QuotaTier`)**:
   - `STANDARD`: Defaults to runtime properties (`deltaflow.security.rate-limit.default-rate`, `default-burst`, typically `100` / `200`).
   - `GROWTH`: Sustained `1000` req/s, Burst `2000` tokens.
   - `ENTERPRISE`: Sustained `5000` req/s, Burst `10000` tokens.
   - `CUSTOM`: Administrator-supplied explicit `sustainedRate` and `burstCapacity`.
2. **Real-Time Multi-Node Synchronization**:
   - When `TenantQuotaService.upsertQuota(...)` creates or updates a tenant's quota policy:
     a. Persists the updated row in PostgreSQL (`tenant_quota_policies`).
     b. Updates Redis key `deltaflow:ratelimit:policy:<tenantId>` (a lightweight Redis bucket storing `burstCapacity|sustainedRate|enabled|version`).
     c. Invokes Redisson `RRateLimiter.setRate(RateType.OVERALL, burstCapacity, 1, RateIntervalUnit.SECONDS)` directly so existing token buckets immediately adopt the new ceiling across the entire cluster without service restarts.
   - On request admission (`TenantRateLimiterService.tryConsume`):
     a. Reads policy version / effective burst from Redis policy key (with local millisecond-cached lookup or direct read) or falls back to `tenant_quota_policies` table / configured defaults (`defaultBurst`, `defaultRate`).
     b. Ensures `X-RateLimit-Limit` returns the tenant's active limit dynamically across all pods.

### Rationale
- **100% Backward Compatibility**: Tenants without database rows continue inheriting `deltaflow.security.rate-limit.default-burst`, keeping all existing rate-limit tests green.
- **Zero Restart Scaling**: Upgrading a tenant from `STANDARD` to `ENTERPRISE` takes effect immediately across every running pod.

### Alternatives Considered
- *Spring Cloud Config refresh events (`@RefreshScope`)*: Requires external message bus configuration and reloads beans unnecessarily; Redis + PostgreSQL provides atomic, zero-downtime persistence natively.

---

## 2. Decision 2: Four-Eyes (Dual-Control) Governance Workflow

### Context
Currently, `POST /api/v1/dashboard/sagas/{sagaId}/intervene` (`OperatorInterventionService`) and `POST /api/v1/cluster/retention/trigger` (`IdempotencyRetentionService`) execute immediately when called by an operator. Institutional financial operations require strict separation of duties ("Four-Eyes Principle") so critical overrides and bulk purges require approval from a second independent `ROLE_ADMIN`.

### Decision
Introduce a configurable Dual-Control interception and approval engine toggled via `deltaflow.governance.four-eyes.enabled` (default `false` in dev/test for backward compatibility; overridable to `true` in staging/production and governance tests):

1. **Action Enumeration (`GovernanceActionType`)**:
   - `SAGA_FORCE_COMPENSATE`
   - `SAGA_FORCE_RETRY`
   - `RETENTION_PURGE`
   - `TENANT_QUOTA_OVERRIDE`
   Evaluated strictly via exhaustive Java 21 `switch` dispatch (Constitutional Principle III).
2. **Submission Interception (HTTP 202 Accepted)**:
   - When `four-eyes.enabled=true`:
     - `POST /api/v1/dashboard/sagas/{sagaId}/intervene` and `POST /api/v1/cluster/retention/trigger` delegate to `GovernanceApprovalService.submitOrExecute(...)`.
     - Persists a `GovernanceApprovalRequest` in `governance_approval_requests` with status `PENDING_APPROVAL`, initiator username (`SecurityPrincipal.principalId()`), target ID, JSON payload, business justification, and SLA deadline (`Instant.now().plus(expirationMinutes)`).
     - Emits immutable `APPROVAL_REQUESTED` audit event and SSE broadcast without mutating balances or purging rows.
     - Returns HTTP `202 Accepted` containing the `ApprovalDecisionResponse` (`pendingApproval: true`, `approvalId`, `status: "PENDING_APPROVAL"`).
3. **Co-Sign Execution & Concurrency Safety**:
   - `POST /api/v1/governance/approvals/{approvalId}/approve` (requires `ROLE_ADMIN`):
     - Acquires database row lock via `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`findByIdForUpdate`).
     - Validates status is `PENDING_APPROVAL` (returns `409 Conflict` if already approved/rejected/executed).
     - Checks SLA expiration (`expiresAt.isBefore(Instant.now())`); if expired, saves `EXPIRED`, emits `APPROVAL_EXPIRED`, and returns `409 Conflict`.
     - Validates `approverPrincipalId != requestedBy` (case-insensitive); if equal, logs `APPROVAL_SELF_SIGN_REJECTED` and throws `403 Forbidden`.
     - Executes the underlying intervention inside the transactional boundary (re-verifying lease fences and saga state via `OperatorInterventionService` / `IdempotencyRetentionService`), updates status to `EXECUTED`, logs `APPROVAL_GRANTED`, and emits SSE notification.
4. **Distinct Admin Login Support (`AuthApiController`)**:
   - Extend credential lookup in `AuthApiController` to recognize distinct `ROLE_ADMIN` usernames (`admin`, `admin2`, and `admin-*` accounts such as `admin-alice`, `admin-bob`) while rejecting invalid passwords and non-admin credentials identically to Milestone 11.

### Rationale
- **Double-Spend & Double-Execution Safe**: `PESSIMISTIC_WRITE` row locking prevents two concurrent second admins from executing an intervention twice, and execution delegates directly into `OperatorInterventionService` so all lease-safety and monotonic fencing checks still execute atomically.
- **Zero Regression**: Defaulting `deltaflow.governance.four-eyes.enabled=false` guarantees all 119 existing single-operator tests pass unmodified.

### Alternatives Considered
- *Stateless cryptographic JWT countersigning tokens passed manually in headers*: Poor operator UX (operators don't copy/paste signed blobs out-of-band); database-backed Pending Approvals queue integrates natively with the React console and SSE updates.

---

## 3. Decision 3: Leader-Coordinated Automated Dead-Letter & Webhook Replay Scheduler

### Context
Currently, `OutboxEvent` rows reaching `DEAD_LETTER` and `WebhookIngressRecord` rows in `FAILED` state require manual intervention (`/api/v1/dashboard/dlq/{eventId}/replay` or manual client retry). When a downstream broker or handler experiences a brief transient outage, manual replay creates operational friction.

### Decision
Build `AutomatedDeadLetterReplayScheduler` coordinated across cluster instances:

1. **Single-Leader Scheduling (`ClusterLeaderElectionService`)**:
   - Executes on `@Scheduled(fixedDelayString = "${deltaflow.replay-scheduler.poll-interval-ms:15000}")`.
   - Checks `deltaflow.replay-scheduler.enabled`, `leaderElectionService.isLeader()`, and shared PostgreSQL `replay_scheduler_state.paused == false`. Standby nodes skip scheduling.
2. **Exponential Backoff with Jitter**:
   - Delay formula:
     $$\text{delayMs} = \min(\text{maxBackoffMs}, \text{baseBackoffMs} \times 2^{\text{attempt}}) \times (1 \pm \text{jitterRatio})$$
   - Configurable defaults: `base-backoff-ms=5000`, `max-backoff-ms=300000`, `max-attempts=3`, `jitter-ratio=0.2`, `batch-size=25`.
   - When an outbox `DEAD_LETTER` item has `autoRetryExhausted = false` and `(nextAutoRetryAt IS NULL OR nextAutoRetryAt <= now)`:
     - Checks `CircuitBreakerRegistry` for active `OPEN` breakers (`outbox`, `kafka`, `webhook`, etc.); if open, defers cleanly without burning attempt counts!
     - Re-queues `OutboxEvent` to `PENDING` (resetting `retryCount=0` for `OutboxPublisher` dispatch, incrementing `autoRetryCount`), OR executes direct publication attempt via `DomainEventPublisher` (Wait: invoking `DomainEventPublisher.publish(event)` directly OR re-enqueuing cleanly? THINK CAREFULLY!! Let's check!).
     - **Important Architectural Choice**: Invoking direct retry inside `AutomatedDeadLetterReplayScheduler` via `DomainEventPublisher.publish(event)` for `DEAD_LETTER` outbox events (under `PESSIMISTIC_WRITE` row claim) vs setting back to `PENDING`:
       If we simply reset `status = PENDING`, then `OutboxPublisher` immediately runs `maxRetries` (5) times at full poll speed and loses track of `autoRetryCount` unless `autoRetryCount` / backoff is checked! Whereas if `AutomatedDeadLetterReplayScheduler` claims due `DEAD_LETTER` rows (`FOR UPDATE SKIP LOCKED`) and directly attempts `domainEventPublisher.publish(event)`:
       - On success: transitions `OutboxEvent` to `PUBLISHED`, sets `publishedAt`, logs `OUTBOX_AUTO_REPLAYED`, increments scheduler metrics!
       - On failure: increments `autoRetryCount`; if `autoRetryCount >= maxAttempts`, marks `autoRetryExhausted = true` and emits `OUTBOX_AUTO_REPLAY_EXHAUSTED`; otherwise computes `nextAutoRetryAt` with exponential backoff + jitter and keeps `DEAD_LETTER` for the next backoff window!
     - Same clean loop for retryable `WebhookIngressRecord` rows (`status = "FAILED"`, `payloadJson != null`, `autoRetryExhausted = false`): re-verifies target `SagaInstance` is still `SUSPENDED` (if compensated/completed/failed, marks `REJECTED_ZOMBIE` cleanly and stops retrying!), invokes `sagaCoordinator.resumeSaga(...)`, marks `COMPLETED` on success or applies exponential backoff / exhaustion on failure!
3. **Cluster-Shared Control State**:
   - Stored in `replay_scheduler_state` row (`id = "dlq-auto-replay"`), exposing `pause(operator, reason)`, `resume(operator)`, `runNow()`, and `getStatus()` via `GovernanceApiController`.

### Rationale
Direct attempt with `DomainEventPublisher.publish(event)` and `SagaCoordinator.resumeSaga(...)` gives exact exponential backoff timing between attempts, keeps poison pills isolated from healthy `OutboxPublisher` `PENDING` queues, and works synchronously during deterministic integration tests!

---

## 4. Decision 4: Operator Governance Console UI Architecture

### Decision
Extend the React 18 SPA (`frontend/src/`) cleanly:
- Add a fifth tab **`Governance & Quotas`** (`activeTab === 'governance'`) rendering `GovernanceDashboard.tsx` containing 3 clear sections:
  1. **Four-Eyes Pending Approvals Queue**: Filterable list of requests (`PENDING_APPROVAL`, `EXECUTED`, `REJECTED`, `EXPIRED`), displaying action badge, target ID, initiator, justification, SLA timer, Approve / Reject modal buttons (explicitly locked with tooltip if `currentUser === requestedBy` or user lacks `ROLE_ADMIN`).
  2. **Multi-Tier Tenant Quota Manager**: Interactive table & upsert drawer to inspect and promote/customize tenant quota tiers (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) synced live with backend Redis limiters.
  3. **Automated DLQ & Webhook Replay Control Card**: Displays leader ownership, active/paused status, total auto-replayed/exhausted counters, configuration parameters, and Pause/Resume + Trigger Now admin controls.
- Update `InterventionModal.tsx` and `ClusterTopologyDashboard.tsx` to detect `pendingApproval: true` (HTTP `202 Accepted`) responses and display clear confirmation ("Queued for Four-Eyes co-sign approval (`approvalId`)") instead of treating 202 as a failure or immediate mutation.
