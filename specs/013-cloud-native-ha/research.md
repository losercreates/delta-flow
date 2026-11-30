# Research & Architectural Decisions: Cloud-Native Scale & High Availability

**Feature**: `013-cloud-native-ha`  
**Date**: 2026-11-30  
**Status**: Completed  

---

## 1. Decision 1: Intelligent PostgreSQL Read/Write Split Routing Architecture

### Context
DeltaFlow's transactional core handles high-throughput financial transfers requiring ACID guarantees, Write-Ahead Logging (`saga_instances`, `saga_steps`), and distributed lock leases. Simultaneously, the Operator Dashboard, DAG visualizer, and compliance auditing tools issue frequent read-only queries (e.g., retrieving saga states, inspecting idempotency records, exporting chained audit logs). If read-only traffic runs against the primary transactional database, it contends for connection pool slots (HikariCP) and triggers buffer pool churn, degrading transaction settlement latency.

### Decision
Implement a dynamic read/write split DataSource routing layer in Spring Boot using `AbstractRoutingDataSource` wrapped with `LazyConnectionDataSourceProxy`:

1. **Routing Key Lookup**:
   A custom `ReplicationRoutingDataSource` extends Spring's `AbstractRoutingDataSource` and overrides `determineCurrentLookupKey()`. It checks:
   ```java
   boolean isReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
   return isReadOnly ? DataSourceType.REPLICA : DataSourceType.PRIMARY;
   ```
2. **Deferred Connection Binding (`LazyConnectionDataSourceProxy`)**:
   In standard Spring Data JPA, a database connection is acquired as soon as a transaction starts, *before* the `@Transactional(readOnly = true)` attribute is fully synchronized. Wrapping the target `AbstractRoutingDataSource` in `LazyConnectionDataSourceProxy` defers actual connection checkout until the first JDBC statement executes, ensuring the correct lookup key is inspected.
3. **Graceful Fallback**:
   If no replica DataSource is configured (e.g. in standalone development or test environments) or if the replica pool is empty, the routing data source gracefully falls back to the `PRIMARY` DataSource without throwing errors.
4. **Replica Load Balancing**:
   When multiple read replicas are configured (`deltaflow.datasource.replicas`), the router employs round-robin selection among healthy replicas.

### Rationale
- **Zero Impact on Sagas**: Write transactions (`@Transactional`) unconditionally bind to the primary database, strictly preserving Constitutional Principle I (Zero Double-Spend) and Principle II (Zombie Fencing).
- **Transparent to Application Code**: Service methods simply declare `@Transactional(readOnly = true)` without needing custom repository qualifiers or manual DataSource switching.
- **Backward Compatibility**: Local and CI profiles without replicas continue functioning seamlessly on a single PostgreSQL instance.

### Alternatives Considered
- *Dual `EntityManagerFactory` configurations*: Requires explicit repository splitting (e.g., `ReadRepository` vs `WriteRepository`), adding cognitive overhead and breaking standard Spring Data JPA interfaces.
- *Database-level connection proxies (pgpool-II, PgBouncer read routing)*: Adds external infrastructure complexity and network hops; lacks fine-grained transaction-aware context from Spring.

---

## 2. Decision 2: Multi-Topology Redis Configuration in Redisson

### Context
Currently, DeltaFlow connects to Redis via a single server endpoint (`deltaflow.redis.address: redis://localhost:6379`). In enterprise banking production environments, single Redis instances represent an unacceptable single point of failure. Deployments require either Redis Sentinel (for high-availability primary/replica failover) or Redis Cluster (for horizontal sharding across nodes).

### Decision
Extend `RedissonConfig.java` to support a dynamic topology selector property: `deltaflow.redis.topology` with values `standalone` (default), `sentinel`, and `cluster`.

```yaml
deltaflow:
  redis:
    topology: ${DELTAFLOW_REDIS_TOPOLOGY:standalone} # standalone | sentinel | cluster
    address: ${REDIS_URL:redis://localhost:6379}
    sentinel:
      master-name: ${DELTAFLOW_REDIS_SENTINEL_MASTER:mymaster}
      nodes: ${DELTAFLOW_REDIS_SENTINEL_NODES:redis://localhost:26379,redis://localhost:26380,redis://localhost:26381}
      scan-interval-ms: ${DELTAFLOW_REDIS_SENTINEL_SCAN_INTERVAL:2000}
    cluster:
      nodes: ${DELTAFLOW_REDIS_CLUSTER_NODES:redis://localhost:7000,redis://localhost:7001,redis://localhost:7002}
      scan-interval-ms: ${DELTAFLOW_REDIS_CLUSTER_SCAN_INTERVAL:2000}
    password: ${DELTAFLOW_REDIS_PASSWORD:}
```

1. **Standalone Mode**: Configures Redisson `useSingleServer()`, matching existing development and Docker Compose behavior.
2. **Sentinel Mode**: Configures Redisson `useSentinelServers()`, setting `masterName`, adding sentinel node URLs, and configuring automatic master monitoring and failover subscription.
3. **Cluster Mode**: Configures Redisson `useClusterServers()`, adding cluster entry node URLs, scan intervals for topology refresh, and slot-aware command routing.

### Rationale
- **High Availability**: Redis Sentinel enables automated primary failover in <3 seconds without dropping active distributed locks or requiring application restarts.
- **Cloud Native**: Fits standard Kubernetes Redis operators (e.g. Bitnami Redis Sentinel / Redis Cluster).
- **Compile-Time Exhaustion**: The topology type is modeled as a Java 21 enum (`RedisTopology`) and evaluated via an exhaustive `switch` pattern check (Constitutional Principle III).

### Alternatives Considered
- *Spring Data Redis `LettuceConnectionFactory`*: While Spring Data Redis supports Sentinel/Cluster, DeltaFlow relies on Redisson for distributed locks (`RLock`), semaphores, and rate limiters (`RRateLimiter`). Native Redisson topology configuration provides optimal locking guarantees.

---

## 3. Decision 3: Production Kubernetes Helm Chart Architecture

### Context
DeltaFlow has containerized Dockerfiles and a Docker Compose stack, but lacks standardized Kubernetes packaging for enterprise deployment. Operating in cloud Kubernetes clusters (EKS, GKE, AKS, OpenShift) requires declarative manifests for rolling deployments, autoscaling, resource governance, disruption handling, and ingress streaming.

### Decision
Author a production-ready Helm chart in `charts/deltaflow/` with the following structure:

```text
charts/deltaflow/
├── Chart.yaml              # Chart definition (apiVersion v2, version 0.1.0, appVersion 0.0.1)
├── values.yaml             # Configurable parameters (images, replicas, resources, ingress)
├── .helmignore             # Build ignore file
└── templates/
    ├── _helpers.tpl        # Common naming and label templates
    ├── configmap.yaml      # Environment variable configurations
    ├── secret.yaml         # Sensitive credentials (passwords, JWT secrets)
    ├── deployment-backend.yaml # Spring Boot backend Deployment (Virtual Threads tuned)
    ├── deployment-frontend.yaml# React / Nginx frontend Deployment
    ├── service-backend.yaml# ClusterIP service for backend (:8080)
    ├── service-frontend.yaml# ClusterIP service for frontend (:80)
    ├── ingress.yaml        # Ingress routing with unbuffered SSE annotations
    ├── hpa-backend.yaml    # HorizontalPodAutoscaler for backend
    └── pdb-backend.yaml    # PodDisruptionBudget for backend HA
```

### Key Manifest Specifications

1. **Virtual Thread Resource Tuning**:
   Project Loom virtual threads handle high concurrent I/O with small memory footprints compared to traditional platform threads. Default sizing:
   - Backend CPU Request: `500m`, Limit: `2000m`
   - Backend Memory Request: `1Gi`, Limit: `2Gi`
   - Java Options: `-XX:+UseG1GC -XX:MaxRAMPercentage=75.0`
2. **Horizontal Pod Autoscaling (HPA)**:
   - Target metrics: Average CPU utilization at 70%.
   - Min replicas: `2`, Max replicas: `10`.
   - Scale-down stabilization window: `300s` to prevent pod thrashing under bursty financial workloads.
3. **Pod Disruption Budget (PDB)**:
   - `minAvailable: 1` (or `maxUnavailable: 1` when replicas $\ge 2$), ensuring that node drains, spot terminations, or rolling upgrades never leave the cluster without an active instance.
4. **Ingress Configuration**:
   - Standard path `/api/` routing to `deltaflow-backend:8080`.
   - Exact path `/api/v1/dashboard/stream` annotated with:
     ```yaml
     nginx.ingress.kubernetes.io/proxy-buffering: "off"
     nginx.ingress.kubernetes.io/proxy-read-timeout: "86400"
     nginx.ingress.kubernetes.io/proxy-send-timeout: "86400"
     ```
   - Root path `/` routing to `deltaflow-frontend:80`.

### Rationale
Helm provides standard declarative packaging, GitOps integration (ArgoCD / Flux), parameterized environment overlays (staging vs production), and automated validation via `helm lint`.

---

## 4. Decision 4: Testcontainers Integration Testing Strategy

### Context
In accordance with Constitutional Principle IV (Test-Driven & Chaos-Verified), no mocks may be used for database routing or distributed caching. Integration tests must verify real routing behavior against live containers.

### Decision
1. **`DatabaseRoutingIntegrationTest`**:
   - Spins up two distinct PostgreSQL containers via Testcontainers: `Primary PG` and `Replica PG`.
   - Populates both databases with identifiable data or seeds.
   - Executes write repository methods and asserts writes commit exclusively to `Primary PG`.
   - Executes `@Transactional(readOnly = true)` query methods and asserts queries read exclusively from `Replica PG`.
   - Simulates primary-only fallback when no replica URL is configured.
2. **`RedisTopologyConfigurationTest`**:
   - Tests Redisson configuration builders for `standalone`, `sentinel`, and `cluster` topology models, validating server addresses, master names, and scan intervals.
