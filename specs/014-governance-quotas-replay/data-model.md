# Data Model & Persistence Schemas: Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay

**Feature**: `014-governance-quotas-replay`  
**Date**: 2026-12-02  
**Status**: Completed  

---

## 1. Database Schema Extensions (Flyway `V8__governance_quotas_dlq_scheduler.sql`)

```mermaid
erDiagram
    TENANT_QUOTA_POLICIES {
        varchar tenant_id PK
        varchar tier "STANDARD | GROWTH | ENTERPRISE | CUSTOM"
        bigint sustained_rate
        bigint burst_capacity
        boolean enabled
        varchar description
        varchar updated_by
        timestamptz created_at
        timestamptz updated_at
    }

    GOVERNANCE_APPROVAL_REQUESTS {
        uuid approval_id PK
        varchar action_type "SAGA_FORCE_COMPENSATE | SAGA_FORCE_RETRY | RETENTION_PURGE | TENANT_QUOTA_OVERRIDE"
        varchar target_id
        jsonb payload_json
        varchar justification
        varchar requested_by
        varchar approved_by
        varchar status "PENDING_APPROVAL | EXECUTED | REJECTED | EXPIRED | FAILED"
        varchar decision_reason
        jsonb result_summary
        timestamptz created_at
        timestamptz expires_at
        timestamptz decided_at
        bigint version
    }

    REPLAY_SCHEDULER_STATE {
        varchar scheduler_id PK
        boolean paused
        varchar paused_by
        varchar pause_reason
        timestamptz paused_at
        bigint total_auto_replayed
        bigint total_exhausted
        timestamptz last_run_at
        timestamptz updated_at
    }

    OUTBOX_EVENTS {
        uuid event_id PK
        varchar status
        int auto_retry_count
        timestamptz next_auto_retry_at
        boolean auto_retry_exhausted
    }

    WEBHOOK_INGRESS_RECORDS {
        uuid id PK
        varchar status
        text payload_json
        int auto_retry_count
        timestamptz next_auto_retry_at
        boolean auto_retry_exhausted
    }
```

### 1.1 Migration DDL Overview

- **`tenant_quota_policies`**: Stores dynamic per-tenant throughput contracts (`tier`, `sustained_rate`, `burst_capacity`, `enabled`).
- **`governance_approval_requests`**: Durable Four-Eyes Dual-Control queue indexed on `(status, expires_at)` for fast pending approval and SLA sweep queries.
- **`replay_scheduler_state`**: Cluster-shared singleton row (`scheduler_id = 'dlq-auto-replay'`) synchronizing pause state and recovery counters across pods.
- **`outbox_events` & `webhook_ingress_records`**: Extended with `auto_retry_count`, `next_auto_retry_at`, `auto_retry_exhausted` (and `payload_json` on webhooks) backed by partial indexes covering only retryable failures (`WHERE status = 'DEAD_LETTER' AND auto_retry_exhausted = FALSE`, etc.).

---

## 2. State Machines & Domain Enums

### 2.1 Four-Eyes Approval Lifecycle (`ApprovalStatus`)

```mermaid
stateDiagram-v2
    [*] --> PENDING_APPROVAL: Operator initiates protected action
    PENDING_APPROVAL --> EXECUTED: Distinct ROLE_ADMIN approves (before expiresAt)
    PENDING_APPROVAL --> FAILED: Distinct ROLE_ADMIN approves (execution error / stale lease)
    PENDING_APPROVAL --> REJECTED: Authorized ROLE_ADMIN rejects
    PENDING_APPROVAL --> EXPIRED: Server clock passes expiresAt SLA
```

| Field | Constraints | Description |
| :--- | :--- | :--- |
| `actionType` | `GovernanceActionType` enum | `SAGA_FORCE_COMPENSATE`, `SAGA_FORCE_RETRY`, `RETENTION_PURGE`, `TENANT_QUOTA_OVERRIDE` |
| `requestedBy` | Non-blank `varchar(128)` | Principal ID of initiating operator |
| `approvedBy` | Nullable `varchar(128)` | Must satisfy `!approvedBy.equalsIgnoreCase(requestedBy)` on decision |
| `status` | `ApprovalStatus` enum | `PENDING_APPROVAL`, `EXECUTED`, `REJECTED`, `EXPIRED`, `FAILED` |
| `expiresAt` | Non-null UTC `Instant` | Server-computed deadline (`createdAt + expirationMinutes`) |

### 2.2 Multi-Tier Tenant Quota Model (`QuotaTier`)

| Tier | Default Sustained Rate (req/s) | Default Burst Capacity | Description |
| :--- | :---: | :---: | :--- |
| `STANDARD` | `100` *(or configured `default-rate`)* | `200` *(or configured `default-burst`)* | Baseline multi-tenant default |
| `GROWTH` | `1000` | `2000` | Mid-market financial partner tier |
| `ENTERPRISE` | `5000` | `10000` | Institutional settlement throughput tier |
| `CUSTOM` | Caller-defined (`>= 1`) | Caller-defined (`>= 1`) | Bespoke contractual quota override |

### 2.3 Exponential Backoff Schedule Formula

$$\text{nextDelayMs} = \min(\text{maxBackoffMs},\ \text{baseBackoffMs} \times 2^{\text{attempt}}) \times (1 + \text{random}([-\text{jitter}, +\text{jitter}]))$$

- **Attempt `0 -> 1`**: ~`5s` (`baseBackoffMs = 5000`)
- **Attempt `1 -> 2`**: ~`10s`
- **Attempt `2 -> 3`**: ~`20s`
- **Attempt `>= maxAttempts (3)`**: Transitions `autoRetryExhausted = true` and emits `OUTBOX_AUTO_REPLAY_EXHAUSTED` / `WEBHOOK_AUTO_REPLAY_EXHAUSTED`.
