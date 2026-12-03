-- Flyway Migration: V8__governance_quotas_dlq_scheduler.sql
-- Multi-tier tenant rate quotas, Four-Eyes approval workflow, and automated DLQ/webhook retry scheduling

-- 1. Dynamic Multi-Tier Tenant Quota Policies
CREATE TABLE IF NOT EXISTS tenant_quota_policies (
    tenant_id VARCHAR(64) PRIMARY KEY,
    tier VARCHAR(32) NOT NULL DEFAULT 'STANDARD',
    sustained_rate BIGINT NOT NULL,
    burst_capacity BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    description VARCHAR(256),
    updated_by VARCHAR(128),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tenant_quota_policies_tier
    ON tenant_quota_policies (tier, enabled);

-- 2. Four-Eyes (Dual-Control) Governance Approval Requests
CREATE TABLE IF NOT EXISTS governance_approval_requests (
    approval_id UUID PRIMARY KEY,
    action_type VARCHAR(64) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    payload_json JSONB NOT NULL,
    justification VARCHAR(512) NOT NULL,
    requested_by VARCHAR(128) NOT NULL,
    approved_by VARCHAR(128),
    status VARCHAR(32) NOT NULL,
    decision_reason VARCHAR(512),
    result_summary JSONB,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    decided_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_governance_approvals_status_expires
    ON governance_approval_requests (status, expires_at);

CREATE INDEX IF NOT EXISTS idx_governance_approvals_requester
    ON governance_approval_requests (requested_by, status);

-- 3. Cluster-Shared Automated Dead-Letter Replay Scheduler Control State
CREATE TABLE IF NOT EXISTS replay_scheduler_state (
    scheduler_id VARCHAR(64) PRIMARY KEY,
    paused BOOLEAN NOT NULL DEFAULT FALSE,
    paused_by VARCHAR(128),
    pause_reason VARCHAR(512),
    paused_at TIMESTAMP WITH TIME ZONE,
    total_auto_replayed BIGINT NOT NULL DEFAULT 0,
    total_exhausted BIGINT NOT NULL DEFAULT 0,
    last_run_at TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO replay_scheduler_state (scheduler_id, paused, total_auto_replayed, total_exhausted)
VALUES ('dlq-auto-replay', FALSE, 0, 0)
ON CONFLICT (scheduler_id) DO NOTHING;

-- 4. Automated Exponential-Backoff Metadata on Outbox Events
ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS auto_retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_auto_retry_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS auto_retry_exhausted BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_outbox_events_auto_retry_due
    ON outbox_events (status, auto_retry_exhausted, next_auto_retry_at)
    WHERE status = 'DEAD_LETTER' AND auto_retry_exhausted = FALSE;

-- 5. Automated Exponential-Backoff Metadata on Webhook Ingress Records
ALTER TABLE webhook_ingress_records
    ADD COLUMN IF NOT EXISTS payload_json TEXT,
    ADD COLUMN IF NOT EXISTS auto_retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_auto_retry_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS auto_retry_exhausted BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_webhook_records_auto_retry_due
    ON webhook_ingress_records (status, auto_retry_exhausted, next_auto_retry_at)
    WHERE status = 'FAILED' AND auto_retry_exhausted = FALSE;
