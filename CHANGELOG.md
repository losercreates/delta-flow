# Changelog

All notable changes to **DeltaFlow** are documented in this file.

---

## [Unreleased] — Milestones 1–14

### Milestone 14 — Advanced Governance, Dynamic Tenant Quotas & Automated DLQ Replay
- Added Flyway `V8__governance_quotas_dlq_scheduler.sql` for persistent tenant quotas, Four-Eyes approval requests, and shared replay scheduler state.
- Implemented `TenantQuotaService` (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) with live Redis `RRateLimiter` synchronization.
- Implemented `GovernanceApprovalService` (Four-Eyes Dual-Control) with `PESSIMISTIC_WRITE` co-sign locking, self-approval rejection (`403`), SLA expiration, and HTTP `202` interception.
- Added cluster-leader-coordinated `AutomatedDeadLetterReplayScheduler` with jittered exponential backoff, circuit-breaker deferral, and pause/resume controls.
- Added the **Governance & Quotas** tab (`GovernanceDashboard.tsx`) in the React Operator Console.

### Milestone 13 — Cloud-Native Scale & High Availability
- Implemented PostgreSQL read/write split routing (`ReplicationRoutingDataSource` + `LazyConnectionDataSourceProxy`) with replica liveness checks and automatic primary failover.
- Extended `RedissonConfig` to support `STANDALONE`, `SENTINEL`, and `CLUSTER` Redis topologies via `deltaflow.redis.topology`.
- Authored production Kubernetes Helm chart under `charts/deltaflow/` with HPA, PDB, ConfigMaps/Secrets, and unbuffered SSE Ingress routing.

### Milestone 12 — Production Hardening, Frontend CI & Real-Time SSE Streaming
- Added parallel Node.js 20 `frontend-build` job in `.github/workflows/ci.yml`.
- Configured unbuffered `/api/v1/dashboard/stream` SSE routing in `frontend/nginx.conf` with 24-hour timeouts.
- Centralized and documented `deltaflow.security.*` properties in `application.yml` and `docker-compose.yml`.

### Milestone 11 — Enterprise Security, Multi-Tenancy RBAC & Distributed Rate Limiting
- Implemented Spring Security 6 stateless JWT Bearer and constant-time `X-API-Key` authentication.
- Added role-based access control (`ROLE_ADMIN`, `ROLE_OPERATOR`, `ROLE_VIEWER`, `ROLE_SERVICE`) and distributed Redis token-bucket rate limiting per `tenantId`.
- Added operator session management and role-gated UI controls to the React dashboard.

### Milestones 1–10 — Core Engine, Resilience, Observability & Clustering
- **Milestones 1–3**: Dual-stage Idempotency Gate (SHA-256 + Redis/PostgreSQL locks), relational WAL Saga Coordinator (`REQUIRES_NEW`), LIFO backward compensation, monotonic fencing tokens, and startup crash recovery.
- **Milestones 4–7**: Transactional Outbox to Redpanda/Kafka, React 18 Operator Console (`@xyflow/react` DAG + SSE), Toxiproxy chaos hardening, OpenTelemetry/Jaeger tracing, Prometheus/Grafana metrics, PCI-DSS masked chained audit trail, and Docker Compose v2 packaging.
- **Milestones 8–10**: HMAC-SHA256 async webhook sagas, Chaos & DLQ Operator Console, Redis cluster leader election, outbox lease reaper, and automated idempotency retention pruning.
