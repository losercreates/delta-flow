# Tasks: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Input**: Design documents from `/specs/014-governance-quotas-replay/`
**Prerequisites**: [plan.md](./plan.md) (required), [spec.md](./spec.md) (required), [research.md](./research.md), [data-model.md](./data-model.md), [contracts/](./contracts/)

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `- [ ] [TaskID] [P?] [Story?] Description with file path`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., [US1], [US2], [US3], [US4])
- Exact file paths and field constraints are specified for every task

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Establish database schema migration and backend/frontend package structure.

- [ ] T001 Create Flyway migration defining `tenant_quota_policies`, `governance_approval_requests`, `replay_scheduler_state`, and retry metadata columns/partial indexes on `outbox_events` and `webhook_ingress_records` in `src/main/resources/db/migration/V8__governance_quotas_dlq_scheduler.sql`
- [ ] T002 [P] Initialize backend/frontend directory structure (`io.deltaflow.governance.*`, `frontend/src/components/governance/`) in workspace

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core domain enums, security RBAC rules, distinct multi-admin authentication, and application configuration bindings that MUST be complete before user stories can be implemented.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [ ] T003 [P] Create QuotaTier enum (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) with baseline defaults (`100/200`, `1000/2000`, `5000/10000`) in `src/main/java/io/deltaflow/governance/domain/QuotaTier.java`
- [ ] T004 [P] Create GovernanceActionType enum (`SAGA_FORCE_COMPENSATE`, `SAGA_FORCE_RETRY`, `RETENTION_PURGE`, `TENANT_QUOTA_OVERRIDE`) and ApprovalStatus enum (`PENDING_APPROVAL`, `APPROVED`, `EXECUTED`, `REJECTED`, `EXPIRED`, `FAILED`) in `src/main/java/io/deltaflow/governance/domain/GovernanceActionType.java` and `src/main/java/io/deltaflow/governance/domain/ApprovalStatus.java`
- [ ] T005 [P] Update `src/main/java/io/deltaflow/security/config/SecurityConfig.java` adding RBAC authorization rules for `/api/v1/governance/**` (`GET` permitted to `ADMIN`, `OPERATOR`, `VIEWER`; mutations restricted strictly to `ROLE_ADMIN`)
- [ ] T006 [P] Update `src/main/java/io/deltaflow/security/api/AuthApiController.java` allowing distinct `ROLE_ADMIN` operator usernames (`admin`, `admin2`, `admin-*`) to authenticate independently for Four-Eyes co-signing
- [ ] T007 Declare governance and replay scheduler configuration defaults (`deltaflow.governance.four-eyes.enabled: false`, `expiration-minutes: 60`, `deltaflow.replay-scheduler.enabled: true`, `base-backoff-ms: 5000`, `max-backoff-ms: 300000`, `max-attempts: 3`, `jitter-ratio: 0.2`) in `src/main/resources/application.yml`

**Checkpoint**: Foundation ready - user story implementation can now begin in parallel.

---

## Phase 3: User Story 1 - Dynamic Multi-Tier Tenant Quota Management (Priority: P1) 🎯 MVP

**Goal**: Persist tenant throughput tiers (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) in PostgreSQL and synchronize them in real time with the distributed Redis token-bucket rate limiter without service restarts or cross-tenant bleed.

**Independent Test**: Run `DynamicTenantQuotaIntegrationTest` with PostgreSQL and Redis Testcontainers verifying tier defaults, dynamic tier upgrades unlocking throttled tenants immediately, and zero cross-tenant interference.

### Tests for User Story 1

- [ ] T008 [P] [US1] Create Testcontainers integration test in `src/test/java/io/deltaflow/governance/DynamicTenantQuotaIntegrationTest.java` verifying dynamic quota assignment (`STANDARD` vs `ENTERPRISE`), live Redis rate update without restart, `TENANT_QUOTA_UPDATED` audit log, and multi-tenant isolation

### Implementation for User Story 1

- [ ] T009 [P] [US1] Create `TenantQuotaPolicy` JPA entity mapping `tenant_quota_policies` (`tenantId` max 64, `tier` enum, `sustainedRate` > 0, `burstCapacity` > 0, `enabled`, `updatedBy`, `createdAt`, `updatedAt`) in `src/main/java/io/deltaflow/governance/domain/TenantQuotaPolicy.java`
- [ ] T010 [P] [US1] Create quota DTOs (`TenantQuotaPolicyDto`, `UpdateTenantQuotaRequest`) and repository (`TenantQuotaPolicyRepository`) in `src/main/java/io/deltaflow/governance/dto/` and `src/main/java/io/deltaflow/governance/repository/TenantQuotaPolicyRepository.java`
- [ ] T011 [US1] Implement `TenantQuotaService` in `src/main/java/io/deltaflow/governance/service/TenantQuotaService.java` persisting quota policies, publishing Redis sync metadata, updating Redisson `RRateLimiter.setRate()`, and emitting `TENANT_QUOTA_UPDATED` audit events
- [ ] T012 [US1] Enhance `TenantRateLimiterService` in `src/main/java/io/deltaflow/security/service/TenantRateLimiterService.java` to resolve per-tenant dynamic limits from Redis policy metadata / `TenantQuotaPolicyRepository` with automatic fallback to `deltaflow.security.rate-limit.default-burst`
- [ ] T013 [US1] Implement tenant quota REST endpoints (`GET /api/v1/governance/quotas`, `GET /api/v1/governance/quotas/{tenantId}`, `PUT /api/v1/governance/quotas/{tenantId}`) in `src/main/java/io/deltaflow/governance/api/GovernanceApiController.java`
- [ ] T014 [US1] Execute and verify dynamic tenant quota integration test via `mvn test -Dtest=DynamicTenantQuotaIntegrationTest -B`

**Checkpoint**: User Story 1 is fully functional and independently verified as MVP.

---

## Phase 4: User Story 2 - Four-Eyes (Dual-Control) Governance for Critical Interventions (Priority: P1)

**Goal**: Intercept high-impact operator interventions (`FORCE_COMPENSATE`, `FORCE_RETRY`, `RETENTION_PURGE`) when Four-Eyes mode is enabled, enforcing distinct second-admin approval, SLA expiration, pessimistic concurrency locks, and full audit trails.

**Independent Test**: Run `FourEyesGovernanceIntegrationTest` verifying HTTP 202 interception, self-approval rejection (HTTP 403), distinct second-admin execution, concurrent co-sign conflict handling, SLA expiration, and audit chain emission.

### Tests for User Story 2

- [ ] T015 [P] [US2] Create Testcontainers integration test in `src/test/java/io/deltaflow/governance/FourEyesGovernanceIntegrationTest.java` verifying 202 pending queuing, self-approval block (HTTP 403), co-signed execution via second `ROLE_ADMIN`, concurrent co-sign safety, rejection, and SLA expiry

### Implementation for User Story 2

- [ ] T016 [P] [US2] Create `GovernanceApprovalRequest` JPA entity mapping `governance_approval_requests` (`approvalId` UUID, `actionType`, `targetId`, `payloadJson` JSONB, `justification` max 512, `requestedBy`, `approvedBy`, `status`, `expiresAt`, `version`) in `src/main/java/io/deltaflow/governance/domain/GovernanceApprovalRequest.java`
- [ ] T017 [P] [US2] Create governance approval DTOs (`GovernanceApprovalDto`, `CreateApprovalRequestDto`, `ApprovalDecisionRequest`) and `GovernanceApprovalRepository` (including `@Lock(LockModeType.PESSIMISTIC_WRITE)` `findByIdForUpdate`) in `src/main/java/io/deltaflow/governance/dto/` and `src/main/java/io/deltaflow/governance/repository/GovernanceApprovalRepository.java`
- [ ] T018 [US2] Implement `GovernanceApprovalService` in `src/main/java/io/deltaflow/governance/service/GovernanceApprovalService.java` using exhaustive `switch` dispatch across `GovernanceActionType`, enforcing `requestedBy != approvedBy`, SLA expiration sweeps, `PESSIMISTIC_WRITE` execution locking, SSE broadcasts, and immutable audit logging
- [ ] T019 [P] [US2] Wire conditional Four-Eyes interception (`deltaflow.governance.four-eyes.enabled`) returning HTTP 202 Accepted when enabled into `src/main/java/io/deltaflow/dashboard/api/DashboardApiController.java` (`/sagas/{sagaId}/intervene`) and `src/main/java/io/deltaflow/cluster/api/ClusterApiController.java` (`/retention/trigger`)
- [ ] T020 [US2] Add approval workflow REST endpoints (`GET /api/v1/governance/approvals`, `POST /api/v1/governance/approvals`, `POST /api/v1/governance/approvals/{approvalId}/approve`, `POST /api/v1/governance/approvals/{approvalId}/reject`) to `src/main/java/io/deltaflow/governance/api/GovernanceApiController.java`
- [ ] T021 [US2] Execute and verify Four-Eyes governance integration test via `mvn test -Dtest=FourEyesGovernanceIntegrationTest -B`

**Checkpoint**: User Stories 1 and 2 are both functional and independently verified.

---

## Phase 5: User Story 3 - Automated Dead-Letter & Failed Webhook Replay Scheduler (Priority: P2)

**Goal**: Provide a cluster-leader-coordinated recovery scheduler for transient `DEAD_LETTER` outbox events and failed webhook deliveries supporting exponential backoff with jitter, max-attempt exhaustion, circuit-breaker deferral, and operator pause/resume controls.

**Independent Test**: Run `AutomatedDlqReplaySchedulerIntegrationTest` with PostgreSQL, Redis, and Redpanda Testcontainers verifying automatic dead-letter recovery, failed webhook resumption, operator pause/resume halting, and exhaustion cutoff.

### Tests for User Story 3

- [ ] T022 [P] [US3] Create Testcontainers integration test in `src/test/java/io/deltaflow/governance/AutomatedDlqReplaySchedulerIntegrationTest.java` verifying automated outbox dead-letter replay, failed webhook recovery, backoff ceiling exhaustion, and pause/resume controls

### Implementation for User Story 3

- [ ] T023 [P] [US3] Create `ReplaySchedulerState` entity (`schedulerId`, `paused`, `pausedBy`, `pauseReason`, `totalAutoReplayed`, `totalExhausted`), DTOs (`ReplaySchedulerStatusDto`, `ReplaySchedulerPauseRequest`, `ReplayCycleResultDto`), and `ReplaySchedulerStateRepository` in `src/main/java/io/deltaflow/governance/`
- [ ] T024 [P] [US3] Extend `OutboxEvent.java` (`autoRetryCount`, `nextAutoRetryAt`, `autoRetryExhausted`) and `OutboxEventRepository.java` (due `DEAD_LETTER` query with `PESSIMISTIC_WRITE` + `SKIP LOCKED`) in `src/main/java/io/deltaflow/outbox/`
- [ ] T025 [P] [US3] Extend `WebhookIngressRecord.java` (`payloadJson`, `autoRetryCount`, `nextAutoRetryAt`, `autoRetryExhausted`), `WebhookIngressRepository.java`, and `WebhookIngressController.java` (preserving `payloadJson` when saving failed deliveries) in `src/main/java/io/deltaflow/saga/`
- [ ] T026 [US3] Implement `AutomatedDeadLetterReplayScheduler` in `src/main/java/io/deltaflow/governance/service/AutomatedDeadLetterReplayScheduler.java` coordinating via `ClusterLeaderElectionService`, respecting shared `ReplaySchedulerState.paused`, checking Resilience4j `CircuitBreakerRegistry`, computing jittered exponential backoff, executing bounded retries, and emitting audit/SSE events
- [ ] T027 [US3] Add DLQ replay scheduler endpoints (`GET /api/v1/governance/dlq-scheduler/status`, `POST /api/v1/governance/dlq-scheduler/pause`, `POST /api/v1/governance/dlq-scheduler/resume`, `POST /api/v1/governance/dlq-scheduler/run-now`) to `src/main/java/io/deltaflow/governance/api/GovernanceApiController.java`
- [ ] T028 [US3] Execute and verify automated DLQ replay integration test via `mvn test -Dtest=AutomatedDlqReplaySchedulerIntegrationTest -B`

**Checkpoint**: User Stories 1, 2, and 3 are complete and independently verified.

---

## Phase 6: User Story 4 - Operator Governance Console Controls (Priority: P2)

**Goal**: Surface Pending Four-Eyes Approvals, Multi-Tier Tenant Quotas management, and Automated DLQ Replay Scheduler controls inside the React Operator Dashboard with dynamic role-based access enforcement.

**Independent Test**: Run `npm run build` inside `frontend/` verifying zero TypeScript compilation or bundle errors under strict `noUnusedLocals: true` and `strict: true` flags.

### Implementation for User Story 4

- [ ] T029 [P] [US4] Define TypeScript governance interfaces (`TenantQuotaPolicyDto`, `GovernanceApprovalDto`, `ReplaySchedulerStatusDto`, `ReplayCycleResultDto`, `PendingApprovalResponse`) in `frontend/src/types/governance.ts` and API client functions in `frontend/src/services/governanceApi.ts`
- [ ] T030 [US4] Create `GovernanceDashboard` React view in `frontend/src/components/governance/GovernanceDashboard.tsx` providing Pending Approvals queue (self-approval lock indicator, Approve/Reject actions), Tenant Quota Tier editor, and Automated DLQ Replay Pause/Resume card
- [ ] T031 [P] [US4] Update `frontend/src/components/intervention/InterventionModal.tsx` and `frontend/src/components/cluster/ClusterTopologyDashboard.tsx` to display clear confirmation banners when actions queue as HTTP 202 `PENDING_APPROVAL` under Four-Eyes governance
- [ ] T032 [US4] Wire the new `Governance & Quotas` tab into `frontend/src/App.tsx` and verify clean production compilation via `cd frontend && npm run build`

**Checkpoint**: All four user stories complete and integrated cleanly across backend and frontend.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Container orchestration harmonization, full 119+ test regression check, and quickstart validation.

- [ ] T033 [P] Update `docker-compose.yml` adding `DELTAFLOW_FOUR_EYES_ENABLED`, `DELTAFLOW_FOUR_EYES_EXPIRATION_MINUTES`, and `DELTAFLOW_REPLAY_SCHEDULER_ENABLED` environment bindings under `deltaflow-backend`
- [ ] T034 Execute full Maven regression test suite `mvn test -B` verifying zero regression across all 119 existing Testcontainers integration tests plus newly added governance suites
- [ ] T035 Run quickstart validation scenarios 1 through 5 per `specs/014-governance-quotas-replay/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

```mermaid
flowchart TD
    Setup["Phase 1: Setup (T001-T002)"] --> Foundation["Phase 2: Foundational (T003-T007)"]
    Foundation --> US1["Phase 3: US1 - Dynamic Tenant Quotas (T008-T014)"]
    Foundation --> US2["Phase 4: US2 - Four-Eyes Governance (T015-T021)"]
    Foundation --> US3["Phase 5: US3 - Automated DLQ Scheduler (T022-T028)"]
    US1 --> US4["Phase 6: US4 - Operator Governance UI (T029-T032)"]
    US2 --> US4
    US3 --> US4
    US4 --> Polish["Phase 7: Polish & Full Verification (T033-T035)"]
```

- **Setup (Phase 1)**: Can start immediately.
- **Foundational (Phase 2)**: Depends on Setup; BLOCKS all user stories.
- **User Stories 1, 2, 3**: Depend on Foundational completion. Tests and entities in US1, US2, US3 can run in parallel; updates to shared `GovernanceApiController.java` (T013 → T020 → T027) run sequentially.
- **User Story 4 (Frontend)**: Depends on backend API contract stability from US1–US3.
- **Polish (Phase 7)**: Depends on all user stories completion.

---

## Parallel Execution Opportunities

### Foundational Phase
```bash
Task: "Create QuotaTier enum in src/main/java/io/deltaflow/governance/domain/QuotaTier.java"
Task: "Create GovernanceActionType and ApprovalStatus enums in src/main/java/io/deltaflow/governance/domain/"
Task: "Update SecurityConfig.java with /api/v1/governance/** RBAC rules"
Task: "Update AuthApiController.java to allow distinct admin2 / admin-* principals"
```

### Across Backend Stories (Post-Foundation)
- Entities and repositories for US1 (`TenantQuotaPolicy`), US2 (`GovernanceApprovalRequest`), and US3 (`ReplaySchedulerState`, `OutboxEvent`, `WebhookIngressRecord`) touch separate files and can be implemented concurrently.
- Frontend types/API client (`T029`) and modal 202 updates (`T031`) can proceed alongside backend verification.

---

## Implementation Strategy

### MVP First (User Story 1 Only)
1. Complete Phase 1: Setup (`T001`–`T002`)
2. Complete Phase 2: Foundational (`T003`–`T007`)
3. Complete Phase 3: User Story 1 (`T008`–`T014`)
4. **STOP and VALIDATE**: Run `DynamicTenantQuotaIntegrationTest` independently

### Incremental Delivery
1. **MVP Increment**: Dynamic Multi-Tier Tenant Quotas synchronized across PostgreSQL and Redis.
2. **Increment 2**: Strict Four-Eyes Dual-Control Governance for critical interventions.
3. **Increment 3**: Leader-coordinated Automated Dead-Letter & Webhook Replay Scheduler.
4. **Increment 4**: React Operator Governance Console controls (`GovernanceDashboard.tsx`).
5. **Final Verification**: Full Maven regression (`mvn test -B`) and frontend Vite build (`npm run build`).
