# Quickstart Validation Guide: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Feature**: `014-governance-quotas-replay`  
**Date**: 2026-12-02  

This guide provides runnable validation scenarios to verify dynamic multi-tier tenant quotas, Four-Eyes (Dual-Control) governance workflows, automated DLQ/webhook backoff replay, frontend SPA compilation, and full Testcontainers regression stability.

---

## Prerequisites

- **Java**: OpenJDK 21 LTS (`java -version`)
- **Maven**: 3.8+ (`mvn -version`)
- **Node.js**: 20+ and npm (`node -v && npm -v`)
- **Docker**: Docker Engine running for Testcontainers (`docker info`)

---

## Scenario 1: Dynamic Multi-Tier Tenant Quotas Verification

Verify that persisting and upgrading tenant tiers (`STANDARD` -> `ENTERPRISE`) updates active Redisson token buckets dynamically without service restarts or cross-tenant interference.

```bash
mvn test -Dtest=DynamicTenantQuotaIntegrationTest -B
```

**Expected Outcome**:
- `STANDARD` vs `ENTERPRISE` tenants enforce distinct burst limits (`X-RateLimit-Limit`).
- Updating a throttled tenant via `PUT /api/v1/governance/quotas/{tenantId}` unlocks higher throughput immediately without restarting Spring Boot.
- `TENANT_QUOTA_UPDATED` audit events are verified.

---

## Scenario 2: Four-Eyes (Dual-Control) Governance Integration Verification

Verify separation of duties, pending queue SLA expiration, self-approval rejection, concurrent co-sign safety, and audit logging.

```bash
mvn test -Dtest=FourEyesGovernanceIntegrationTest -B
```

**Expected Outcome**:
- Direct `/intervene` and `/retention/trigger` requests return HTTP `202 Accepted` (`PENDING_APPROVAL`) when `deltaflow.governance.four-eyes.enabled=true`.
- Self-approval by initiating administrator (`admin`) returns HTTP `403 Forbidden`.
- Approval by a second distinct administrator (`admin2`) transitions to `EXECUTED` atomically, applies the state mutation, and records `APPROVAL_REQUESTED` + `APPROVAL_GRANTED` audit events.
- Expired requests transition to `EXPIRED` cleanly.

---

## Scenario 3: Automated Dead-Letter & Webhook Replay Scheduler Verification

Verify exponential backoff scheduling, leader-only execution, circuit-breaker deferral, operator pause/resume, and max-attempt exhaustion.

```bash
mvn test -Dtest=AutomatedDlqReplaySchedulerIntegrationTest -B
```

**Expected Outcome**:
- Transient `DEAD_LETTER` outbox events and retryable `FAILED` webhooks automatically recover once downstream delivery succeeds.
- Operator pause (`POST /api/v1/governance/dlq-scheduler/pause`) halts scheduled replays until resumed.
- Persistent failures breach `maxAttempts` and mark `autoRetryExhausted=true` cleanly.

---

## Scenario 4: Frontend Operator Console Build & Typecheck

Verify the Governance & Quotas console UI, pending approval controls, and updated intervention modals compile cleanly.

```bash
cd frontend
npm run build
```

**Expected Outcome**:
- Clean TypeScript compilation (`tsc`) and Vite production bundle build (`✓ built in X.XXs`) with zero errors.

---

## Scenario 5: Full Regression Test Suite

Guarantee zero regression across all 119 existing tests plus the newly added governance, quota, and automated replay suites.

```bash
mvn test -B
```

**Expected Outcome**:
- `[INFO] BUILD SUCCESS` with 100% green status across all Testcontainers integration and unit tests.
