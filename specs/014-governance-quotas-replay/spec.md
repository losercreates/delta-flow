# Feature Specification: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Feature Branch**: `014-governance-quotas-replay`  
**Created**: 2026-12-02  
**Status**: Draft  
**Input**: User description: "Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay: Elevate DeltaFlow's financial governance and operational automation with multi-tier dynamic tenant rate quotas, Dual-Control (Four-Eyes) operator approval workflows, and automated exponential-backoff dead-letter replay scheduling. Introduce database-backed Tenant Quota Tiers (STANDARD, GROWTH, ENTERPRISE, CUSTOM) managed via admin REST endpoints and synchronized in real time with the distributed Redis token-bucket rate limiter so enterprise financial clients can scale throughput dynamically without restarts or noisy-neighbor interference. Enforce strict Four-Eyes (Dual-Control) governance (configurable via deltaflow.governance.four-eyes.enabled) requiring two distinct ROLE_ADMIN operators (initiator != approver) to co-sign critical high-impact interventions including manual saga overrides (FORCE_COMPENSATE, FORCE_RETRY) and bulk idempotency retention purges, complete with expiration SLAs, self-approval rejection, immutable audit logs, and a Pending Approvals workflow in the React Operator Dashboard. Implement a cluster-leader-coordinated Automated Dead-Letter & Retry Scheduler supporting configurable exponential backoff with jitter, max-attempt caps, circuit-breaker awareness, and operator pause/resume controls for transient DEAD_LETTER outbox events and failed webhook deliveries. Validate end-to-end via Flyway migrations, React SPA dashboard controls, and Testcontainers integration tests without regressing the existing 119 integration tests."

---

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Dynamic Multi-Tier Tenant Quota Management (Priority: P1)

As a financial platform administrator managing diverse institutional clients, I want to assign and update tenant throughput tiers (`STANDARD`, `GROWTH`, `ENTERPRISE`, and `CUSTOM`) dynamically at runtime, so that high-volume institutional clients can immediately burst to contracted limits while lower-tier or misbehaving clients remain strictly isolated without restarting any platform instances.

**Why this priority**:
Uniform global traffic limits either throttle high-value institutional partners during peak settlement windows or expose the system to noisy-neighbor overload from standard clients. Persistent, dynamically synchronized tenant quotas provide commercial flexibility, protect platform stability, and eliminate maintenance windows for onboarding or upgrading clients.

**Independent Test**:
Can be fully tested by assigning two tenants distinct quota tiers (`STANDARD` and `ENTERPRISE`), issuing sustained burst traffic from both simultaneously, confirming that the standard tenant is throttled once its burst capacity exhausts while the enterprise tenant processes uninterrupted, and then dynamically upgrading the standard tenant's tier and verifying that the higher throughput threshold takes effect immediately without restarting the application.

**Acceptance Scenarios**:
1. **Given** an unconfigured tenant sending financial traffic, **When** requests arrive, **Then** the platform applies the default `STANDARD` quota tier consistently across all cluster nodes.
2. **Given** an administrator assigns `ENTERPRISE` or `CUSTOM` tier thresholds to a specific tenant, **When** the update completes, **Then** the quota configuration persists durably and propagates immediately to active traffic-shaping counters across the cluster without a restart.
3. **Given** one tenant exhausts its allocated burst quota, **When** another tenant within a higher or unexhausted tier continues sending traffic, **Then** the second tenant experiences zero throttling or throughput degradation.

---

### User Story 2 - Four-Eyes (Dual-Control) Governance for Critical Interventions (Priority: P1)

As a financial compliance officer and operations lead, I want critical manual interventions—such as forcing compensation or retry on a halted transfer, or triggering bulk historical record purging—to require authorization from two independent administrators before execution, so that no single compromised account or unilateral human error can alter monetary outcomes or erase operational history.

**Why this priority**:
Banking and payment regulatory frameworks mandate strict separation of duties ("Four-Eyes Principle") for privileged state overrides and bulk data purges. Adding dual-control approval workflows closes an essential financial governance control gap while remaining configurable for lower environments.

**Independent Test**:
Can be fully tested by enabling Dual-Control governance, having Administrator A submit a forced-compensation override or retention purge request (verifying the target transaction remains unchanged in `PENDING_APPROVAL` state), confirming that Administrator A's attempt to co-sign their own request is rejected, and then having Administrator B approve the request via the Operator Console or governance endpoint and verifying that the action executes cleanly with complete audit trail entries.

**Acceptance Scenarios**:
1. **Given** Dual-Control governance is enabled, **When** Administrator A submits a critical intervention (manual transaction override or bulk retention purge), **Then** the system places the request in a `PENDING_APPROVAL` queue with an expiration timestamp without executing the underlying mutation.
2. **Given** an open pending approval request created by Administrator A, **When** Administrator A attempts to approve their own request, **Then** the platform rejects the self-approval and leaves the request pending.
3. **Given** an open pending approval request created by Administrator A, **When** a distinct Administrator B approves the request before its SLA expiration, **Then** the platform executes the approved intervention, verifies active lease safety invariants, and writes immutable audit trail records capturing both operators.
4. **Given** an open pending approval request passes its configured expiration SLA without approval, **When** any operator inspects or attempts to approve it, **Then** the request automatically transitions to `EXPIRED` and cannot be executed.
5. **Given** Dual-Control governance is disabled in configuration, **When** an administrator invokes an intervention directly, **Then** existing single-step intervention behavior continues to operate for backward compatibility.

---

### User Story 3 - Automated Dead-Letter & Failed Webhook Replay Scheduler (Priority: P2)

As a site reliability operator responsible for settlement continuity, I want transient dead-letter events and failed webhook callback deliveries to be automatically retried by the active cluster leader using bounded exponential backoff with jitter and health awareness, so that temporary downstream outages recover hands-free without exhausting dependencies or requiring manual replay clicks.

**Why this priority**:
During transient external gateway or broker hiccups, dead-letter events accumulate. Automated, leader-coordinated replay reduces operational toil and shortens recovery times, while circuit-breaker awareness and operator pause controls ensure automated retries never exacerbate an ongoing outage.

**Independent Test**:
Can be fully tested by allowing transient failures to dead-letter a domain event or webhook delivery, observing the active cluster leader schedule and execute exponential-backoff retries automatically once downstream health recovers, confirming that retry pauses occur when the scheduler is paused or downstream circuit breakers are open, and verifying permanent marking once maximum retry ceilings are reached.

**Acceptance Scenarios**:
1. **Given** eligible dead-letter events or retryable failed webhook deliveries and an active healthy cluster leader, **When** the scheduled replay window elapses, **Then** only the single active leader dispatches retries using exponential backoff with randomized jitter and updates attempt counters.
2. **Given** a downstream circuit breaker is open or an operator triggers a scheduler pause from the Operator Console, **When** a scheduled cycle triggers, **Then** automatic replays defer cleanly without incrementing failure penalties until resumed or downstream health recovers.
3. **Given** a persistent poison-pill failure exceeds the configured maximum automated retry attempts, **When** the final attempt fails, **Then** the item stops automatic retries, records terminal exhaustion in the audit log, and remains available for manual investigation.

---

### User Story 4 - Operator Governance Console Controls (Priority: P2)

As an operations administrator using the web management console, I want dedicated interactive views to manage tenant quota tiers, co-sign or reject pending Four-Eyes approval requests, and monitor or pause automated dead-letter replay scheduling, so that financial governance and recovery automation can be operated safely without relying on manual CLI commands.

**Why this priority**:
Enterprise security and recovery workflows are only practical in high-stress production incidents when operators have clear visual context—showing who requested an override, the business justification, active tenant quota consumption, and live replay health.

**Independent Test**:
Can be fully tested by authenticating into the web management console with administrator privileges, reviewing pending Four-Eyes requests (confirming initiator identity and justification visibility and approve/reject actions), inspecting/updating a tenant tier, and toggling pause/resume on the dead-letter replay scheduler.

**Acceptance Scenarios**:
1. **Given** an authenticated administrator viewing the Governance console section, **When** pending Dual-Control approvals exist, **Then** the interface displays initiator, action target, justification, remaining SLA countdown, and disabled self-approval feedback if the current user is the initiator.
2. **Given** an authenticated administrator viewing Tenant Quotas, **When** selecting a tenant and updating its tier or limits, **Then** the updated quota policy reflects immediately in the console and backend enforcement layer.
3. **Given** an authenticated viewer or non-admin operator, **When** accessing governance or quota views, **Then** read-only telemetry may remain visible per role policy while mutation controls are locked or hidden.

---

### Edge Cases

- **Concurrent Approval Race Condition**: If two distinct administrators (`Admin B` and `Admin C`) attempt to approve the exact same `PENDING_APPROVAL` request simultaneously, pessimistic concurrency locking must ensure the intervention executes at most once while the second approval attempt receives a clean conflict rejection.
- **Target State Drift Before Co-Sign Approval**: If an in-flight halted transaction completes or is automatically compensated via startup recovery *between* approval request submission and second-admin co-signing, execution during approval must re-validate current transaction state and lease guards, preventing corrupt state transitions or double-spends.
- **Tenant Downgrade Below In-Flight Usage**: When an administrator lowers a tenant's rate or burst quota while active tokens exist in Redis, the distributed bucket configuration must resynchronize cleanly so subsequent requests obey the lower cap within one window cycle.
- **Cluster Leader Failover During Scheduled DLQ Replay**: If the elected leader node crashes mid-batch during automated replay, standby nodes take over leadership after lease expiration and pick up remaining eligible items based on next-retry timestamps without duplicate concurrent execution.
- **Clock Skew & SLA Expiration Precision**: Approval expiration SLAs and exponential backoff next-retry timestamps must always be evaluated using monotonic server UTC timestamps rather than client browser clocks.

---

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST persistently store tenant quota definitions supporting four named tiers (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`), each defining a sustained per-second rate limit and burst token capacity.
- **FR-002**: Administrators MUST be able to create, inspect, and update tenant quota tier assignments dynamically, and quota updates MUST take effect across distributed traffic-shaping limiters immediately without application restart.
- **FR-003**: Tenants without explicit custom quota rows MUST seamlessly default to the configured `STANDARD` tier baseline while maintaining strict per-tenant isolation.
- **FR-004**: The system MUST provide a configurable Four-Eyes (Dual-Control) governance policy that intercepts high-impact interventions (manual state overrides including forced compensation/retry, and bulk expired-record retention purges) when enabled.
- **FR-005**: When Dual-Control governance is enabled, high-impact actions MUST create a persisted `ApprovalRequest` in `PENDING_APPROVAL` state with requester identity, target entity, action payload, business justification, and configurable SLA expiration deadline.
- **FR-006**: The system MUST strictly enforce separation of duties so that the initiating operator can NEVER approve their own pending approval request, rejecting self-approval attempts with an explicit authorization/conflict error.
- **FR-007**: Upon approval by a distinct authorized administrator before the expiration deadline, the system MUST atomically transition the request to `APPROVED` / `EXECUTED` (or `FAILED` if execution guards reject stale state), re-verify active transaction lease fences before applying mutations, and block duplicate co-signs.
- **FR-008**: Administrators MUST also be able to explicitly reject a `PENDING_APPROVAL` request with a rejection reason, transitioning it permanently to `REJECTED` without executing the target mutation.
- **FR-009**: When Dual-Control governance is disabled, administrative interventions MUST preserve immediate single-step execution semantics for backward compatibility with existing workflows and tests.
- **FR-010**: All governance lifecycle events (`APPROVAL_REQUESTED`, `APPROVAL_GRANTED`, `APPROVAL_REJECTED`, `APPROVAL_EXPIRED`), tenant quota mutations (`TENANT_QUOTA_UPDATED`), and automated replay attempts MUST emit immutable, tamper-evident audit trail records.
- **FR-011**: The system MUST provide a cluster-leader-coordinated Automated Dead-Letter & Retry Scheduler that periodically scans eligible dead-letter domain events and retryable failed webhook deliveries and executes bounded replays.
- **FR-012**: Automated replay scheduling MUST enforce configurable exponential backoff with randomized jitter, strict maximum automated retry caps, and automatic pause/deferral when downstream circuit breakers indicate service degradation or when paused by an administrator.
- **FR-013**: Administrators MUST be able to inspect automated scheduler status (running/paused state, active leader, next scheduled retries, attempt counts) and pause or resume automated replay operations dynamically.
- **FR-014**: The Operator Management Console MUST provide dedicated UI workflows for viewing/approving/rejecting pending Dual-Control requests, managing multi-tier tenant rate quotas, and monitoring/toggling automated dead-letter replay scheduling with role-based access enforcement.
- **FR-015**: All newly introduced governance, quota, and automated replay capabilities MUST be verified against real containerized persistence, cache, and messaging dependencies without regressing any of the existing 119 integration tests.

---

### Key Entities

- **TenantQuotaPolicy**:
  - Represents throughput governance assigned to a tenant: `tenantId`, `tier` (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`), `sustainedRatePerSecond`, `burstCapacity`, `enabled`, `updatedBy`, and `updatedAt`.
- **GovernanceApprovalRequest**:
  - Represents a pending or finalized Dual-Control work item: `approvalId`, `actionType` (`SAGA_FORCE_COMPENSATE`, `SAGA_FORCE_RETRY`, `RETENTION_PURGE`, `TENANT_QUOTA_OVERRIDE`), `targetId`, `payloadJson`, `justification`, `requestedBy`, `approvedBy`, `status` (`PENDING_APPROVAL`, `APPROVED`, `EXECUTED`, `REJECTED`, `EXPIRED`), `decisionReason`, `createdAt`, `expiresAt`, and `decidedAt`.
- **DeadLetterReplayMetadata / Schedule**:
  - Tracks automated recovery progression on dead-lettered domain events and retryable failed webhooks: `automatedRetryCount`, `maxAutomatedRetries`, `nextRetryAt`, `lastRetryError`, and `automatedRetryExhausted`.
- **ReplaySchedulerControlState**:
  - Represents cluster-wide operational control for automated DLQ recovery: `paused`, `pausedBy`, `pauseReason`, `pausedAt`, and aggregate replay metrics.

---

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Assigning or upgrading a tenant's quota tier propagates to live traffic enforcement within 2 seconds without service restart, and throttled `STANDARD` tenants induce 0% request failures on concurrent `ENTERPRISE` tenants.
- **SC-002**: When Dual-Control governance is enabled, 100% of direct critical intervention requests enter `PENDING_APPROVAL` instead of mutating balances or purging history immediately, and 100% of self-approval attempts by the initiator are rejected.
- **SC-003**: Under concurrent approval attempts from multiple administrators on the same pending request, exactly 1 execution succeeds while conflicting attempts fail cleanly without duplicate side effects.
- **SC-004**: Transient dead-letter events recover automatically within bounded exponential backoff cycles under healthy downstream conditions, with zero duplicate dispatches across multi-node clusters and immediate halt within 1 polling cycle when paused.
- **SC-005**: 100% of governance mutations, dual-control approvals/rejections, and automated replay actions are traceable end-to-end in the immutable audit trail and verifiable across all automated integration tests without breaking any of the 119 existing test cases.

---

## Assumptions

- Default tier capacity baselines (unless explicitly overridden by configuration or administrator) are: `STANDARD` (100 req/s sustained, 200 burst), `GROWTH` (1,000 req/s sustained, 2,000 burst), and `ENTERPRISE` (5,000 req/s sustained, 10,000 burst).
- Four-Eyes (Dual-Control) governance defaults to disabled (`false`) in standard test/dev defaults so existing single-operator tests continue passing unchanged, and can be enabled via configuration (`true`) in production profiles and dedicated governance verification suites.
- Automated Dead-Letter Replay applies to retryable dead-lettered outbox events and failed webhook callback records flagged for recovery, respecting global circuit breakers and cluster leader leases so standby replicas remain idle.
- Authentication principals already identify distinct usernames and role claims (`ROLE_ADMIN`, `ROLE_OPERATOR`, `ROLE_VIEWER`), allowing reliable `requestedBy != approvedBy` comparison on administrator sessions.
