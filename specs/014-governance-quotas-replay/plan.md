# Implementation Plan: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Branch**: `014-governance-quotas-replay` | **Date**: 2026-12-02 | **Spec**: [spec.md](./spec.md)  
**Input**: Feature specification from `specs/014-governance-quotas-replay/spec.md`  

---

## Summary

This feature upgrades DeltaFlow's enterprise governance and recovery automation across three coordinated capabilities. First, it introduces database-persisted multi-tier tenant throughput policies (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) synchronized in real time to Redis token-bucket limiters (`TenantRateLimiterService`) via Flyway `V8` and `ROLE_ADMIN` REST controls. Second, it implements a configurable Dual-Control ("Four-Eyes") governance engine (`deltaflow.governance.four-eyes.enabled`) intercepting critical interventions (`FORCE_COMPENSATE`, `FORCE_RETRY`, bulk retention purges) into a pessimistically locked `PENDING_APPROVAL` workflow enforcing strict separation of duties (`initiator != approver`), SLA expiration, and complete audit logging. Third, it adds a cluster-leader-coordinated `AutomatedDeadLetterReplayScheduler` performing bounded exponential-backoff retries with jitter, circuit-breaker awareness, and pause/resume controls for transient `DEAD_LETTER` outbox events and failed webhook deliveries, exposed through a new **Governance & Quotas** console tab in the React Operator Dashboard.

---

## Technical Context

**Language/Version**: Java 21 LTS (Temurin / OpenJDK), TypeScript 5.5, React 18  
**Primary Dependencies**: Spring Boot 3.3.5, Spring Data JPA / Hibernate, Spring Security 6, Redisson 3.37.0, Resilience4j 2.2.0, Flyway, Vite 5.4, Lucide React  
**Storage**: PostgreSQL 16 (`V8__governance_quotas_dlq_scheduler.sql`), Redis 7 (Distributed RRateLimiter + policy sync cache)  
**Testing**: Maven Surefire, JUnit 5, Testcontainers (PostgreSQL 16, Redis 7, Redpanda Kafka), Vite TypeScript compiler (`tsc && vite build`)  
**Target Platform**: Linux containers (Docker Compose v2, Kubernetes via Helm chart)  
**Project Type**: Full-stack distributed financial system (Spring Boot backend + React SPA operator console)  
**Performance Goals**: Tenant quota propagation across distributed Redis limiters < 2s without restart; zero cross-tenant degradation; zero double-execution on concurrent Four-Eyes co-signs  
**Constraints**: Preserve 100% compatibility when `four-eyes.enabled=false`; maintain dual-stage idempotency & zombie fencing invariants; zero regression across all 119 existing integration tests  
**Scale/Scope**: Adds Flyway V8 schema, `io.deltaflow.governance.*` backend package, extensions to `SecurityConfig` / `AuthApiController` / `TenantRateLimiterService` / `OperatorInterventionService` / `OutboxEvent` / `WebhookIngressRecord`, React `GovernanceDashboard`, and Testcontainers integration test suites  

---

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Check | Status | Verification Detail |
| :--- | :--- | :---: | :--- |
| **I. Zero Double-Spend** | Dual-Control concurrent approvals and automated webhook retries must preserve zero double-spend & locking invariants. | **PASS** | `GovernanceApprovalRepository` uses `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`findByIdForUpdate`) ensuring at-most-once co-sign execution; `AutomatedDeadLetterReplayScheduler` re-verifies `SagaInstance` status before webhook replay and respects zombie fencing. |
| **II. Backward Compensation** | Forced saga compensation and retry approvals must preserve monotonic fencing tokens and lease guards. | **PASS** | Co-signed execution delegates to `OperatorInterventionService`, which re-checks the 5s active-lease safety guard and advances `fencing_token` before writing `COMPENSATED` / `EXECUTING`. |
| **III. Compile-Time Exhaustion** | Governance action dispatch and quota tier resolution must use strict type-safe Java 21 constructs. | **PASS** | `GovernanceActionType`, `ApprovalStatus`, and `QuotaTier` are modeled as enums and dispatched via exhaustive pattern-matching `switch` expressions without default catch-alls. |
| **IV. TDD & Testcontainers** | New quota, dual-control, and scheduler features must be tested end-to-end against real containers without mocks. | **PASS** | Three dedicated integration suites (`DynamicTenantQuotaIntegrationTest`, `FourEyesGovernanceIntegrationTest`, `AutomatedDlqReplaySchedulerIntegrationTest`) verify real PostgreSQL, Redis, and Kafka containers; existing 119 tests remain 100% green. |
| **V. Immutable Audit Trail** | Every approval, rejection, expiration, quota change, and automated replay must write tamper-evident audit logs. | **PASS** | All events emit structured JSON logs via `AuditLogger` (`APPROVAL_REQUESTED`, `APPROVAL_GRANTED`, `APPROVAL_REJECTED`, `APPROVAL_EXPIRED`, `APPROVAL_SELF_SIGN_REJECTED`, `TENANT_QUOTA_UPDATED`, `OUTBOX_AUTO_REPLAYED`, `WEBHOOK_AUTO_REPLAYED`). |

---

## Project Structure

### Documentation (this feature)

```text
specs/014-governance-quotas-replay/
├── spec.md              # Feature specification
├── plan.md              # Implementation plan (this file)
├── research.md          # Architectural decisions & design rationale
├── data-model.md        # Flyway V8 DDL, ERD, and state machines
├── quickstart.md        # Runnable validation scenarios
├── contracts/           # REST API & property contracts
│   ├── governance-approvals-api.yaml
│   ├── tenant-quotas-api.yaml
│   └── dlq-scheduler-api.yaml
└── checklists/
    └── requirements.md  # Quality validation checklist
```

### Source Code Layout

```text
src/main/resources/db/migration/
└── V8__governance_quotas_dlq_scheduler.sql      # Tables & partial indexes

src/main/java/io/deltaflow/governance/           # New domain package
├── domain/
│   ├── QuotaTier.java                           # STANDARD, GROWTH, ENTERPRISE, CUSTOM
│   ├── GovernanceActionType.java                # SAGA_FORCE_COMPENSATE, SAGA_FORCE_RETRY, RETENTION_PURGE, TENANT_QUOTA_OVERRIDE
│   ├── ApprovalStatus.java                      # PENDING_APPROVAL, EXECUTED, REJECTED, EXPIRED, FAILED
│   ├── TenantQuotaPolicy.java                   # JPA entity
│   ├── GovernanceApprovalRequest.java           # JPA entity
│   └── ReplaySchedulerState.java                # JPA singleton control entity
├── dto/
│   ├── TenantQuotaPolicyDto.java
│   ├── UpdateTenantQuotaRequest.java
│   ├── GovernanceApprovalDto.java
│   ├── CreateApprovalRequestDto.java
│   ├── ApprovalDecisionRequest.java
│   ├── ReplaySchedulerStatusDto.java
│   ├── ReplaySchedulerPauseRequest.java
│   └── ReplayCycleResultDto.java
├── repository/
│   ├── TenantQuotaPolicyRepository.java
│   ├── GovernanceApprovalRepository.java        # PESSIMISTIC_WRITE locking & expiry sweep
│   └── ReplaySchedulerStateRepository.java
├── service/
│   ├── TenantQuotaService.java                  # DB + Redis live quota synchronization
│   ├── GovernanceApprovalService.java           # Dual-Control Four-Eyes orchestrator
│   └── AutomatedDeadLetterReplayScheduler.java  # Leader-coordinated exponential backoff replay
└── api/
    └── GovernanceApiController.java             # /api/v1/governance/** endpoints

src/main/java/io/deltaflow/
├── security/
│   ├── service/TenantRateLimiterService.java    # Dynamic per-tenant policy lookup & Redis RRateLimiter sync
│   ├── api/AuthApiController.java               # Support distinct admin2 / admin-* principals
│   └── config/SecurityConfig.java               # RBAC rules for /api/v1/governance/**
├── dashboard/api/DashboardApiController.java    # Optional Four-Eyes interception -> 202 Accepted
├── cluster/api/ClusterApiController.java        # Optional Four-Eyes interception -> 202 Accepted
├── outbox/
│   ├── domain/OutboxEvent.java                  # auto_retry_count, next_auto_retry_at, auto_retry_exhausted
│   └── repository/OutboxEventRepository.java    # Due dead-letter lookup with SKIP LOCKED
└── saga/
    ├── domain/WebhookIngressRecord.java         # payload_json, auto_retry_count, next_auto_retry_at
    ├── repository/WebhookIngressRepository.java # Due failed webhook lookup
    └── webhook/WebhookIngressController.java    # Persist payload_json on failure for automated recovery

src/main/resources/application.yml               # Declare deltaflow.governance.* & deltaflow.replay-scheduler.*

frontend/src/
├── types/governance.ts
├── services/governanceApi.ts
├── components/governance/GovernanceDashboard.tsx
├── components/intervention/InterventionModal.tsx
├── components/cluster/ClusterTopologyDashboard.tsx
└── App.tsx                                      # Add Governance & Quotas tab

src/test/java/io/deltaflow/governance/
├── DynamicTenantQuotaIntegrationTest.java
├── FourEyesGovernanceIntegrationTest.java
└── AutomatedDlqReplaySchedulerIntegrationTest.java
```

---

## Complexity Tracking

*No constitutional violations or unjustified complexity introduced.*
