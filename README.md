# DeltaFlow

> **Distributed Idempotency, Transactional Saga Orchestrator & Financial Governance Engine**

[![Java](https://img.shields.io/badge/Java-21%20LTS-ED8B00?style=flat&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-6DB33F?style=flat&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791?style=flat&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?style=flat&logo=redis&logoColor=white)](https://redis.io/)
[![Redpanda](https://img.shields.io/badge/Kafka-Redpanda-E31C3D?style=flat&logo=apachekafka&logoColor=white)](https://redpanda.com/)
[![React](https://img.shields.io/badge/React-18-61DAFB?style=flat&logo=react&logoColor=black)](https://react.dev/)
[![Helm](https://img.shields.io/badge/Kubernetes-Helm%20v3-0F1689?style=flat&logo=helm&logoColor=white)](charts/deltaflow/)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

DeltaFlow is a high-consistency coordination proxy, transactional saga orchestrator, and financial governance platform engineered to guarantee **exactly-once execution**, **durable backward compensation**, and **zero double-spend** for distributed financial APIs.

---

## Table of Contents

- [The Problem](#the-problem)
- [Architecture](#architecture)
- [Key Capabilities](#key-capabilities)
- [Tech Stack](#tech-stack)
- [Getting Started](#getting-started)
- [Kubernetes Deployment (Helm)](#kubernetes-deployment-helm)
- [Configuration Reference](#configuration-reference)
- [Testing & Verification](#testing--verification)
- [Documentation & Community](#documentation--community)

---

## The Problem

Distributed financial systems and payment gateways routinely encounter partial failures:
- **Duplicate Debits**: A payment request times out over the network while the debit succeeds remotely, and client retries double-charge the customer.
- **Payload Tampering**: A client reuses an `Idempotency-Key` with an altered payload (e.g., modified amount or destination account).
- **In-Flight Contention & Zombie Workers**: Concurrent retries race across worker nodes, or a crashed worker's delayed response arrives after compensation has already settled.
- **Noisy-Neighbor Overload**: High-volume tenant bursts starve other institutional clients sharing the same control plane.
- **Unilateral Operational Risk**: Manual state overrides or bulk data purges lack dual-control separation of duties.

DeltaFlow resolves these with a dual-stage idempotency gate, a relational Write-Ahead Log (WAL) saga engine, monotonic zombie fencing, distributed multi-tier rate limiting, and Four-Eyes governance—all without proprietary XML/YAML DSLs.

---

## Architecture

```mermaid
flowchart LR
    Client["Client / Operator"] -->|"JWT / X-API-Key"| Sec["Spring Security 6<br/>RBAC & Auth"]
    Sec --> Rate["Redis Token-Bucket<br/>Multi-Tier Quotas"]
    Rate --> Gate["Idempotency Gate<br/>(SHA-256 + 2-Phase Lock)"]

    Gate -->|"CACHED (RESOLVED)"| Client
    Gate -->|"ACQUIRED (PROCESSING)"| Saga["Saga Coordinator<br/>(PostgreSQL WAL)"]

    Saga -->|"REQUIRES_NEW"| PrimaryDB[("PostgreSQL Primary<br/>WAL & Locks")]
    Saga --> Outbox["Transactional Outbox<br/>(Kafka / Redpanda)"]
    Saga --> Audit["Chained Hash Audit<br/>(PCI-DSS Masked)"]

    ReadAPI["Forensics / DAG / Audit"] -->|"@Transactional(readOnly)"| ReplicaDB[("PostgreSQL Read Replica<br/>Auto-Failover to Primary")]
    PrimaryDB -.->|"Replication"| ReplicaDB

    Leader["Redis Leader Election<br/>(Standalone / Sentinel / Cluster)"] -.-> Reaper["Lease Reaper &<br/>Auto DLQ Replay"]
    UI["React 18 Operator Console<br/>(XYFlow DAG, SSE, Governance)"] <-->|"Unbuffered SSE / REST"| Saga
```

---

## Key Capabilities

- **Dual-Stage Idempotency Gate**: SHA-256 payload digest verification (`422` / `409` on tampering), primary Redisson distributed locking with automatic PostgreSQL `PESSIMISTIC_WRITE` fallback, and cached terminal replay (`Idempotency-Status: CACHED`).
- **Relational WAL Saga Engine & Backward Compensation**: Commits step intent (`REQUIRES_NEW`) before external calls, executes LIFO reverse compensation on failure, enforces monotonic `fencing_token` zombie rejection, and runs startup crash recovery (`SagaRecoveryScanner`).
- **Async Webhook Sagas**: Suspends long-running workflows (`3DS`, clearing callbacks) and resumes them via HMAC-SHA256 authenticated webhooks with anti-replay timestamp windows.
- **Transactional Outbox & Automated DLQ Replay**: `FOR UPDATE SKIP LOCKED` outbox relay to Redpanda/Kafka with a cluster-leader-coordinated `AutomatedDeadLetterReplayScheduler` supporting jittered exponential backoff, Resilience4j circuit-breaker deferral, and pause/resume controls.
- **Enterprise Security, RBAC & Dynamic Tenant Quotas**: Dual-mode stateless auth (JWT Bearer for operators, constant-time SHA-256 `X-API-Key` for services), role hierarchy (`ROLE_ADMIN`, `ROLE_OPERATOR`, `ROLE_VIEWER`, `ROLE_SERVICE`), and database-backed tenant quota tiers (`STANDARD`, `GROWTH`, `ENTERPRISE`, `CUSTOM`) synced live to Redis.
- **Four-Eyes (Dual-Control) Governance**: Configurable (`deltaflow.governance.four-eyes.enabled`) separation-of-duties workflow requiring two distinct `ROLE_ADMIN` operators (`initiator != approver`) to co-sign manual saga overrides and bulk retention purges, with `PESSIMISTIC_WRITE` concurrency locking and SLA expiration.
- **Cloud-Native Scale & High Availability**: PostgreSQL read/write split routing (`ReplicationRoutingDataSource` + `LazyConnectionDataSourceProxy`) with automatic primary failover, dynamic Redis topologies (`STANDALONE`, `SENTINEL`, `CLUSTER`), and a production Kubernetes Helm chart (`charts/deltaflow/`).
- **Operator Management Console**: React 18 + TypeScript SPA featuring an interactive `@xyflow/react` DAG visualizer, unbuffered real-time SSE telemetry, Idempotency Inspector, Toxiproxy Chaos Injector, Cluster Topology view, and Governance & Quotas dashboard.

---

## Tech Stack

| Layer | Technology | Purpose |
| :--- | :--- | :--- |
| **Runtime** | Java 21 LTS | Sealed interfaces, pattern matching, Virtual Threads, Structured Concurrency |
| **Backend** | Spring Boot 3.3.5 | Web, Data JPA, Hibernate 6, Spring Security 6, Actuator, Micrometer |
| **Database** | PostgreSQL 16 + Flyway | ACID WAL journals (`V1`–`V8`), `JSONB`, `PESSIMISTIC_WRITE` locks, read-replica routing |
| **Cache & Locks** | Redis 7 & Redisson 3.37 | Distributed locks, leader election, token-bucket rate limiting (Standalone / Sentinel / Cluster) |
| **Messaging** | Redpanda (Kafka API) | Transactional outbox domain event streaming & dead-letter topics |
| **Resilience** | Resilience4j 2.2 | Circuit breakers, retries, and Toxiproxy chaos verification |
| **Observability** | OpenTelemetry, Jaeger, Prometheus, Grafana | W3C `traceparent` propagation, OTLP traces, PromQL dashboards, chained SHA-256 audit logs |
| **Frontend** | React 18, TypeScript, Vite, Tailwind, Nginx | Interactive DAG console, Governance UI, unbuffered SSE reverse proxy |
| **Cloud-Native** | Docker Compose v2 & Helm v3 | 8-service local stack and Kubernetes manifests (HPA, PDB, SSE Ingress) |

---

## Getting Started

### Prerequisites

- **Java**: OpenJDK 21 LTS
- **Maven**: 3.9+
- **Node.js**: 20 LTS & npm 10+ (for frontend development)
- **Docker & Docker Compose v2** (for full stack & Testcontainers)

### Option A: One-Command Docker Compose Stack (Recommended)

Launch the 8-service production stack (Backend, Frontend/Nginx, PostgreSQL, Redis, Redpanda Kafka, Jaeger, Prometheus, Grafana):

```bash
# Start all services with health checks
docker compose up -d
# (or: make up)

# Verify container health
docker compose ps

# Run smoke test suite
make smoke
```

| Service | Container | Port | URL |
| :--- | :--- | :---: | :--- |
| **Operator Console** | `deltaflow-frontend` | `3000` | `http://localhost:3000` |
| **DeltaFlow API** | `deltaflow-backend` | `8080` | `http://localhost:8080/swagger-ui.html` |
| **Grafana** | `deltaflow-grafana` | `3001` | `http://localhost:3001` |
| **Jaeger UI** | `deltaflow-jaeger` | `16686` | `http://localhost:16686` |
| **Prometheus** | `deltaflow-prometheus` | `9090` | `http://localhost:9090` |
| **PostgreSQL 16** | `deltaflow-postgres` | `5432` | `localhost:5432` |
| **Redis 7** | `deltaflow-redis` | `6379` | `localhost:6379` |
| **Redpanda Kafka** | `deltaflow-kafka` | `9092` | `localhost:9092` |

### Option B: Local Development

```bash
# 1. Start PostgreSQL & Redis
docker compose up -d deltaflow-db deltaflow-redis

# 2. Run Spring Boot backend
mvn spring-boot:run -Dspring-boot.run.jvmArguments="--enable-preview"

# 3. Run React frontend dev server
cd frontend && npm ci && npm run dev
```

---

## Kubernetes Deployment (Helm)

DeltaFlow includes a production Helm chart under [`charts/deltaflow/`](charts/deltaflow/) featuring Virtual Thread JVM tuning, `HorizontalPodAutoscaler` (`autoscaling/v2`), `PodDisruptionBudget` (`policy/v1`), and dedicated unbuffered SSE `Ingress` routing.

```bash
# Validate chart syntax and rendered manifests
bash scripts/validate-helm-chart.sh

# Install into Kubernetes
helm upgrade --install deltaflow charts/deltaflow \
  --namespace deltaflow \
  --create-namespace
```

---

## Configuration Reference

Key environment overrides declared in [`src/main/resources/application.yml`](src/main/resources/application.yml) and [`docker-compose.yml`](docker-compose.yml):

| Variable | Default | Description |
| :--- | :--- | :--- |
| `DELTAFLOW_ENFORCE_AUTH` | `false` | Enforce strict JWT / `X-API-Key` authentication (`true` in production) |
| `DELTAFLOW_JWT_SECRET` | *(dev 256-bit key)* | HMAC-SHA256 signing secret for operator JWTs |
| `DELTAFLOW_RATE_LIMIT_ENABLED` | `true` | Enable distributed Redisson token-bucket rate limiting |
| `DELTAFLOW_FOUR_EYES_ENABLED` | `false` | Require distinct second-admin approval for critical overrides & retention purges |
| `DELTAFLOW_REPLAY_SCHEDULER_ENABLED` | `true` | Enable leader-coordinated exponential-backoff DLQ & webhook replay |
| `DELTAFLOW_REDIS_TOPOLOGY` | `standalone` | Redis topology mode: `standalone`, `sentinel`, or `cluster` |
| `DELTAFLOW_DATASOURCE_ROUTING_ENABLED` | `true` | Route `@Transactional(readOnly = true)` queries to configured read replicas |

---

## Testing & Verification

All integration tests run against real containerized PostgreSQL, Redis, Redpanda, and Toxiproxy instances via **Testcontainers** (zero mocks for database, lock, or broker layers).

```bash
# Full backend unit & Testcontainers integration suite (128 tests)
mvn test -B

# Frontend TypeScript check & production bundle
cd frontend && npm ci && npm run build

# Infrastructure & CI contract validators
python3 scripts/validate-ci-workflow.py
bash scripts/validate-nginx-conf.sh
bash scripts/validate-helm-chart.sh
```

---

## Documentation & Community

- [Contributing Guide](CONTRIBUTING.md) — Development setup, testing standards, and pull request workflow
- [Security Policy](SECURITY.md) — Vulnerability reporting and security architecture overview
- [Changelog](CHANGELOG.md) — Release history across Milestones 1–14
- [License](LICENSE) — Apache License 2.0
