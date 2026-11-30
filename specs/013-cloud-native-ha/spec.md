# Feature Specification: Cloud-Native Scale & High Availability

**Feature Branch**: `013-cloud-native-ha`  
**Created**: 2026-11-30  
**Status**: Draft  
**Input**: User description: "Cloud-Native Scale & High Availability: Elevate DeltaFlow to tier-1 enterprise scale with dynamic multi-topology Redis clustering, PostgreSQL read-replica query routing, and production Kubernetes orchestration. Extend RedissonConfig to dynamically support standalone, Redis Sentinel, and Redis Cluster deployment topologies via deltaflow.redis.topology (standalone, sentinel, cluster) with automated failover and master-replica node discovery. Implement intelligent PostgreSQL read/write split routing using Spring's AbstractRoutingDataSource and TransactionSynchronizationManager to automatically direct write transactions (saga WAL intents, state transitions, lease coordination, outbox events) to the primary database while routing read-only queries (@Transactional(readOnly = true) for idempotency forensics, DAG inspection, and audit exports) to read replicas. Author a production-grade Kubernetes Helm chart (charts/deltaflow) containing Deployment specifications with Virtual Thread resource tuning, Horizontal Pod Autoscaler (HPA) targeting CPU and in-flight saga lag, PodDisruptionBudget (PDB) for zero-downtime rolling upgrades, ConfigMaps/Secrets bindings, and Ingress routing with unbuffered SSE annotations. Validate through comprehensive Testcontainers integration tests verifying read-replica failover, multi-topology Redis connections, and zero regression across the existing 109 integration tests."

---

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Read-Heavy Analytics & Forensics Query Offloading via Read-Replica Routing (Priority: P1)

As a financial operations analyst, compliance auditor, or support engineer querying transaction histories, audit exports, and DAG execution flows, I want read-only analytics and forensic inspection traffic to automatically route to database read replicas, so that heavy read volume never contends with or degrades the latency and throughput of mission-critical money transfer sagas executing on the primary database.

**Why this priority**:
In high-throughput financial systems, operational dashboards, audit log extractions, and compliance reporting generate heavy, multi-row read queries. If these share the primary transactional database pool, connection starvation and lock escalation can delay time-critical debit/credit WAL entries. Routing read-only queries to dedicated replicas provides transactional isolation and scales read capacity horizontally.

**Independent Test**:
Can be fully tested by configuring primary and replica database instances, executing read-only forensic inspection endpoints (`/api/v1/dashboard/sagas`, `/api/v1/audit/events`) alongside concurrent write-heavy saga dispatches (`/api/v1/transfers`), and verifying that all read operations execute exclusively against the replica pool while write operations execute against the primary.

**Acceptance Scenarios**:
1. **Given** a read-only transactional request (such as querying saga history or exporting audit records), **When** processed by the system, **Then** the database routing mechanism directs the query to an available read replica without opening a connection on the primary database.
2. **Given** a write-active financial transaction (such as initiating a transfer, updating step execution state, or recording outbox events), **When** processed by the system, **Then** the database routing mechanism binds the transaction to the primary database.
3. **Given** an environment with no read replicas configured (such as local development or standalone testing), **When** requests execute, **Then** the system gracefully falls back to using the primary database for both read and write queries without errors.

---

### User Story 2 - Enterprise High-Availability Distributed Caching & Automatic Failover (Priority: P1)

As a cloud infrastructure engineer managing DeltaFlow in production, I want the distributed locking, idempotency leasing, and rate-limiting infrastructure to dynamically support enterprise Redis topologies (standalone, Sentinel, and Cluster), so that Redis node hardware failures or network partitions trigger automatic failover without interrupting active financial transfers or causing double-spend vulnerabilities.

**Why this priority**:
Standalone Redis represents a single point of failure in enterprise environments. Financial production environments mandate high-availability Redis Sentinel (with automatic primary election) or Redis Cluster (with multi-shard partitioning). Supporting dynamic topology selection ensures zero downtime and resilient lease coordination across cloud zones.

**Independent Test**:
Can be fully tested by deploying DeltaFlow against a multi-node Redis Sentinel or Cluster topology, injecting a simulated master failure, and observing that in-flight idempotency lease checks and rate-limiting token acquisitions automatically recover within seconds without dropping requests or corrupting lock state.

**Acceptance Scenarios**:
1. **Given** an environment configured with Redis Sentinel topology, **When** the application starts, **Then** it automatically discovers the current master and slave nodes from Sentinel sentinels and coordinates locks seamlessly.
2. **Given** an active cluster operating under Sentinel topology, **When** the master Redis node fails or is terminated, **Then** the system detects the new master elected by Sentinel and resumes distributed lock acquisition without application restart.
3. **Given** an environment configured with Redis Cluster topology, **When** keys are hashed across shards, **Then** distributed locks and rate-limiting counters are routed to appropriate shard masters with cross-slot safety.

---

### User Story 3 - Cloud-Native Elastic Orchestration & Zero-Downtime Deployment via Helm (Priority: P2)

As a Kubernetes platform SRE deploying DeltaFlow into containerized enterprise infrastructure, I want a standardized, production-grade Helm chart with automated horizontal autoscaling (HPA) and disruption budgets (PDB), so that DeltaFlow can elastically scale pods during market traffic spikes, maintain minimum quorum during cluster upgrades, and route real-time telemetry smoothly through ingress.

**Why this priority**:
Transitioning from local Docker Compose to cloud-native Kubernetes requires robust orchestration manifests: resource requests/limits tuned for Virtual Threads, HPA for load elasticity, PodDisruptionBudgets to prevent accidental outages during node maintenance, and Ingress routing optimized for unbuffered Server-Sent Events.

**Independent Test**:
Can be fully tested by deploying the Helm chart into a Kubernetes cluster (or local Minikube/Kind), verifying that all pods, services, autoscalers, disruption budgets, and ingress rules initialize cleanly with passing health probes, and simulating rolling pod termination to confirm zero downtime.

**Acceptance Scenarios**:
1. **Given** the DeltaFlow Helm chart (`charts/deltaflow`), **When** installed with custom values, **Then** it successfully deploys backend and frontend workloads with configured replicas, environment bindings, and secrets.
2. **Given** sustained high traffic or elevated CPU load, **When** thresholds are reached, **Then** the Horizontal Pod Autoscaler automatically provisions additional backend replicas up to the configured maximum.
3. **Given** a Kubernetes cluster node drain or rolling deployment, **When** pods are rescheduled, **Then** the PodDisruptionBudget ensures minimum healthy replicas remain active, preventing service interruption.
4. **Given** the Ingress configuration, **When** clients connect to `/api/v1/dashboard/stream`, **Then** traffic routes with proxy buffering disabled to preserve real-time streaming semantics.

---

## Edge Cases

- **Read Replica Replication Delay**: If a client initiates a money transfer and immediately polls the saga status before the read replica has replicated the WAL entry, the client might receive a stale or missing record. The system must support safe read-your-writes handling or explicit primary fallback for freshly created transactions when requested.
- **Complete Read Replica Outage**: If all configured read replicas become unreachable, read-only queries must automatically fail over to the primary database rather than failing user requests.
- **Split-Brain Sentinel Election**: If a network partition splits Redis Sentinel nodes, Redisson client quorum checks must prevent stale lock leases from being granted on isolated nodes.
- **Rapid Pod Autoscaling Thrashing (Flapping)**: HPA scaling policies must incorporate stabilization windows (e.g., 300s scale-down delay) to prevent rapid pod creation and termination cycles under fluctuating transaction loads.
- **Graceful Shutdown under Loom Virtual Threads**: During pod termination, backend pods must honor a 30-second termination grace period to allow in-flight saga compensation or commitment steps to settle before SIGKILL.

---

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST implement dynamic database routing that inspects transaction read-only status and routes `@Transactional(readOnly = true)` queries to a designated replica DataSource.
- **FR-002**: The system MUST route all write transactions (WAL logging, saga step execution, idempotency state transitions, outbox events, lock records) to the primary database DataSource.
- **FR-003**: The database routing infrastructure MUST support seamless fallback to the primary DataSource if no read replicas are defined or if all read replicas are temporarily unavailable.
- **FR-004**: The system MUST support dynamic Redis topology configuration via `deltaflow.redis.topology` supporting `standalone`, `sentinel`, and `cluster` modes.
- **FR-005**: In `sentinel` mode, the system MUST configure master name, sentinel node addresses, connection pool sizes, and scan intervals to support automated master election and failover.
- **FR-006**: In `cluster` mode, the system MUST configure cluster node entry points, partition scanning intervals, and slot mapping to ensure distributed locks and rate limits operate correctly across shards.
- **FR-007**: The repository MUST provide a production-ready Helm chart located in `charts/deltaflow` defining configurable values for environment, replica counts, resources, and ingress.
- **FR-008**: The Helm chart MUST define Kubernetes `Deployment` resources for backend and frontend components with tuned CPU/memory requests, limits, and liveness/readiness HTTP probes targeting `/actuator/health`.
- **FR-009**: The Helm chart MUST include a `HorizontalPodAutoscaler` (HPA) resource configured to scale backend pod replicas based on CPU utilization and configurable metric targets.
- **FR-010**: The Helm chart MUST include a `PodDisruptionBudget` (PDB) resource specifying `minAvailable` or `maxUnavailable` pod constraints during voluntary disruptions and rolling updates.
- **FR-011**: The Helm chart MUST provide an `Ingress` resource with path routing for SPA static content, general REST APIs, and dedicated unbuffered annotations for `/api/v1/dashboard/stream`.
- **FR-012**: All new high-availability and routing features MUST be verified through Testcontainers integration tests without regressing any of the existing 109 integration tests.

---

### Key Entities & Configuration Structures

- **DataSource Routing Topology**:
  - `Primary DataSource`: Read-write transactional database connection pool.
  - `Replica DataSource(s)`: Read-only query connection pool(s) with load balancing.
  - `Routing Context / Resolver`: Dynamic key lookup mapping `@Transactional(readOnly)` state to active pool.
- **Redis Connection Model**:
  - `Topology Type`: Enum (`STANDALONE`, `SENTINEL`, `CLUSTER`).
  - `Sentinel Configuration`: Master name, list of sentinel host:port endpoints, password.
  - `Cluster Configuration`: List of cluster node host:port endpoints, scan interval, password.
- **Cloud-Native Helm Artifacts (`charts/deltaflow`)**:
  - `Chart.yaml`: Helm chart metadata (name, version, appVersion, description).
  - `values.yaml`: Default configuration parameters for replicas, container images, ingress, HPA, and PDB.
  - `templates/`: Manifest templates for Deployment, Service, ConfigMap, Secret, Ingress, HPA, and PDB.

---

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Primary database write pool connection saturation is reduced by at least 60% during high-volume read-only audit exports and dashboard polling operations.
- **SC-002**: In a multi-node Redis Sentinel environment, simulated primary node failure results in automatic lock coordination recovery within 5 seconds with zero orphaned locks or double-spends.
- **SC-003**: The DeltaFlow Helm chart installs cleanly on Kubernetes with all pods reaching healthy status and passing readiness checks within 45 seconds of launch.
- **SC-004**: During a rolling pod upgrade on Kubernetes with PodDisruptionBudget enabled, 100% of in-flight financial transfer requests complete successfully with zero HTTP 5xx errors.
- **SC-005**: 100% of existing 109 Testcontainers integration tests continue to pass with green status, preserving complete backward compatibility with standalone development setups.

---

## Assumptions

- Read replica replication between PostgreSQL primary and replica instances is asynchronous with sub-second replication latency under normal network conditions.
- Redis Sentinel deployments feature at least three sentinel nodes to guarantee a voting quorum during master node failure.
- Kubernetes clusters targeted for deployment provide an Ingress Controller (e.g. Ingress Nginx or Traefik) capable of honoring stream buffering annotations.
- Default configuration settings retain single-node PostgreSQL and standalone Redis behavior for local development and standard CI environments so developer setup remains lightweight.
