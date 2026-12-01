# Tasks: Cloud-Native Scale & High Availability

**Input**: Design documents from `/specs/013-cloud-native-ha/`
**Prerequisites**: [plan.md](./plan.md) (required), [spec.md](./spec.md) (required), [research.md](./research.md), [data-model.md](./data-model.md), [contracts/](./contracts/)

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `- [ ] [TaskID] [P?] [Story?] Description with file path`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., [US1], [US2], [US3])
- Exact file paths are specified for every task

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Initialize Helm chart directory structure and shared infrastructure ignore files.

- [X] T001 Initialize chart directory structure and ignore rules in `charts/deltaflow/` and `charts/deltaflow/.helmignore`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core enums and property bindings that MUST be complete before user stories can be implemented.

**⚠️ CRITICAL**: All user story implementations depend on these foundational data structures.

- [X] T002 [P] Create DataSourceType enum (`PRIMARY`, `REPLICA`) in `src/main/java/io/deltaflow/common/datasource/DataSourceType.java`
- [X] T003 [P] Create RedisTopology enum (`STANDALONE`, `SENTINEL`, `CLUSTER`) in `src/main/java/io/deltaflow/common/redis/RedisTopology.java` with exhaustive string parser
- [X] T004 [P] Create DatabaseRoutingProperties binding configuration for `deltaflow.datasource.*` in `src/main/java/io/deltaflow/common/datasource/DatabaseRoutingProperties.java`
- [X] T005 [P] Create RedisProperties binding configuration for `deltaflow.redis.*` in `src/main/java/io/deltaflow/common/redis/RedisProperties.java`

**Checkpoint**: Foundational enums and configuration bindings ready - user story implementation can begin.

---

## Phase 3: User Story 1 - Read-Heavy Analytics & Forensics Query Offloading via Read-Replica Routing (Priority: P1) 🎯 MVP

**Goal**: Automatically route read-only transactional traffic (`@Transactional(readOnly = true)`) to database read replicas while binding all write operations to the primary database.

**Independent Test**: Run `DatabaseRoutingIntegrationTest` with dual PostgreSQL Testcontainers, confirming that write operations commit exclusively to primary and read operations query the replica, with automatic fallback when replicas are absent.

### Tests for User Story 1

- [X] T006 [P] [US1] Create Testcontainers integration test in `src/test/java/io/deltaflow/common/datasource/DatabaseRoutingIntegrationTest.java` spinning up dual PostgreSQL containers to verify read/write split routing and primary fallback

### Implementation for User Story 1

- [X] T007 [P] [US1] Implement ReplicationRoutingDataSource extending AbstractRoutingDataSource in `src/main/java/io/deltaflow/common/datasource/ReplicationRoutingDataSource.java` inspecting `TransactionSynchronizationManager.isCurrentTransactionReadOnly()`
- [X] T008 [US1] Implement RoutingDataSourceConfig in `src/main/java/io/deltaflow/common/datasource/RoutingDataSourceConfig.java` configuring primary and replica HikariCP pools wrapped with LazyConnectionDataSourceProxy
- [X] T009 [US1] Declare database routing properties and default mappings in `src/main/resources/application.yml` with constraints: `deltaflow.datasource.routing.enabled: true` (boolean), `primary.url: ${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5432/deltaflow}`, and empty `replicas: []` fallback
- [X] T010 [US1] Run and verify dual-container database routing test via `mvn test -Dtest=DatabaseRoutingIntegrationTest -B`

**Checkpoint**: User Story 1 is fully functional and independently verified.

---

## Phase 4: User Story 2 - Enterprise High-Availability Distributed Caching & Automatic Failover (Priority: P1)

**Goal**: Extend Redisson configuration to dynamically support standalone, Redis Sentinel, and Redis Cluster deployment topologies with automatic failover and master-replica node discovery.

**Independent Test**: Run `RedisTopologyConfigurationTest` validating Redisson client builders across `STANDALONE`, `SENTINEL`, and `CLUSTER` modes.

### Tests for User Story 2

- [X] T011 [P] [US2] Create topology configuration unit test in `src/test/java/io/deltaflow/common/redis/RedisTopologyConfigurationTest.java` verifying Redisson client builders for standalone, sentinel, and cluster modes

### Implementation for User Story 2

- [X] T012 [US2] Refactor `src/main/java/io/deltaflow/common/redis/RedissonConfig.java` to dynamically construct RedissonClient for `STANDALONE`, `SENTINEL` (master-name, nodes, scan-interval-ms), and `CLUSTER` (nodes, scan-interval-ms) topologies using exhaustive pattern matching
- [X] T013 [US2] Declare multi-topology Redis properties in `src/main/resources/application.yml` with constraints: `deltaflow.redis.topology: ${DELTAFLOW_REDIS_TOPOLOGY:standalone}`, `sentinel.master-name: ${DELTAFLOW_REDIS_SENTINEL_MASTER:mymaster}`, `sentinel.scan-interval-ms: 2000`, `cluster.scan-interval-ms: 2000` per `specs/013-cloud-native-ha/contracts/redis-topology-spec.yaml`
- [X] T014 [US2] Run and verify Redis topology configuration tests via `mvn test -Dtest=RedisTopologyConfigurationTest -B`

**Checkpoint**: User Stories 1 and 2 are both functional and testable independently.

---

## Phase 5: User Story 3 - Cloud-Native Elastic Orchestration & Zero-Downtime Deployment via Helm (Priority: P2)

**Goal**: Author a production-grade Kubernetes Helm chart in `charts/deltaflow` featuring Virtual Thread resource tuning, Horizontal Pod Autoscaling (HPA), PodDisruptionBudgets (PDB), and Ingress routing with unbuffered SSE annotations.

**Independent Test**: Execute `scripts/validate-helm-chart.sh` checking `helm lint` and `helm template` output to assert valid Kubernetes resource schemas.

### Tests for User Story 3

- [X] T015 [P] [US3] Create Helm chart lint and template validation test script in `scripts/validate-helm-chart.sh` checking manifest generation for HPA, PDB, unbuffered SSE Ingress, and Deployment probes

### Implementation for User Story 3

- [X] T016 [P] [US3] Create Helm chart metadata in `charts/deltaflow/Chart.yaml` (name: deltaflow, version: 0.1.0, appVersion: 0.0.1, apiVersion: v2)
- [X] T017 [P] [US3] Create default Helm values in `charts/deltaflow/values.yaml` defining backend/frontend replicas, resources (requests: 500m/1Gi, limits: 2000m/2Gi), HPA (70% CPU, 2-10 replicas), PDB (minAvailable: 1), and Ingress configurations per `specs/013-cloud-native-ha/contracts/helm-chart-spec.yaml`
- [X] T018 [P] [US3] Create common template helpers in `charts/deltaflow/templates/_helpers.tpl` for labels, selectors, and resource naming
- [X] T019 [P] [US3] Create ConfigMap and Secret templates in `charts/deltaflow/templates/configmap.yaml` and `charts/deltaflow/templates/secret.yaml`
- [X] T020 [P] [US3] Create Service templates for backend (:8080) and frontend (:80) in `charts/deltaflow/templates/service-backend.yaml` and `charts/deltaflow/templates/service-frontend.yaml`
- [X] T021 [US3] Create backend Deployment template in `charts/deltaflow/templates/deployment-backend.yaml` with virtual-thread JVM parameters, liveness probe (`/actuator/health/liveness`), and readiness probe (`/actuator/health/readiness`)
- [X] T022 [P] [US3] Create frontend Deployment template in `charts/deltaflow/templates/deployment-frontend.yaml` with health probes
- [X] T023 [P] [US3] Create HorizontalPodAutoscaler template in `charts/deltaflow/templates/hpa-backend.yaml` targeting backend CPU utilization
- [X] T024 [P] [US3] Create PodDisruptionBudget template in `charts/deltaflow/templates/pdb-backend.yaml` enforcing minimum available pods
- [X] T025 [P] [US3] Create Ingress template in `charts/deltaflow/templates/ingress.yaml` with dedicated unbuffered SSE annotations (`proxy-buffering: "off"`, `proxy-read-timeout: "86400"`) for `/api/v1/dashboard/stream`
- [X] T026 [US3] Execute Helm validation script via `bash scripts/validate-helm-chart.sh` to confirm 0 lint errors and valid template rendering

**Checkpoint**: All three user stories are complete, independently functional, and verified.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Multi-container harmonization, full regression testing, and quickstart validation.

- [X] T027 [P] Update `docker-compose.yml` adding `DELTAFLOW_REDIS_TOPOLOGY` environment variable mapping to `deltaflow-backend`
- [X] T028 Execute full backend regression test suite `mvn test -B` verifying zero regression across all 109 Testcontainers integration tests
- [X] T029 Run quickstart validation scenarios 1 through 5 per `specs/013-cloud-native-ha/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

```mermaid
flowchart TD
    Setup["Phase 1: Setup (T001)"] --> Foundation["Phase 2: Foundational (T002-T005)"]
    Foundation --> US1["Phase 3: US1 - DB Read/Write Routing (T006-T010)"]
    Foundation --> US2["Phase 4: US2 - Redis Multi-Topology (T011-T014)"]
    Foundation --> US3["Phase 5: US3 - Helm Chart (T015-T026)"]
    US1 --> Polish["Phase 6: Polish & Full Verification (T027-T029)"]
    US2 --> Polish
    US3 --> Polish
```

- **Setup (Phase 1)**: Can start immediately.
- **Foundational (Phase 2)**: Depends on Setup; BLOCKS all user stories.
- **User Stories (Phases 3, 4, 5)**: Depend on Foundational completion.
  - US1, US2, and US3 touch distinct subsystems and can proceed in parallel or sequentially (US1 → US2 → US3).
- **Polish (Phase 6)**: Depends on completion of all user stories.

### User Story Dependencies

- **User Story 1 (P1)**: Touches `io.deltaflow.common.datasource.*`. No dependencies on US2 or US3.
- **User Story 2 (P1)**: Touches `io.deltaflow.common.redis.*`. No dependencies on US1 or US3.
- **User Story 3 (P2)**: Touches `charts/deltaflow/`. No dependencies on US1 or US2.

---

## Parallel Execution Opportunities

### User Story 1
```bash
# Launch integration test verifier and router implementation in parallel:
Task: "Create Testcontainers integration test in src/test/java/io/deltaflow/common/datasource/DatabaseRoutingIntegrationTest.java"
Task: "Implement ReplicationRoutingDataSource extending AbstractRoutingDataSource in src/main/java/io/deltaflow/common/datasource/ReplicationRoutingDataSource.java"
```

### User Story 2
```bash
# Launch topology unit test and property binding in parallel:
Task: "Create topology configuration unit test in src/test/java/io/deltaflow/common/redis/RedisTopologyConfigurationTest.java"
Task: "Refactor src/main/java/io/deltaflow/common/redis/RedissonConfig.java"
```

### User Story 3
```bash
# Launch Helm template files in parallel:
Task: "Create ConfigMap and Secret templates in charts/deltaflow/templates/configmap.yaml and secret.yaml"
Task: "Create Service templates in charts/deltaflow/templates/service-backend.yaml and service-frontend.yaml"
Task: "Create HorizontalPodAutoscaler template in charts/deltaflow/templates/hpa-backend.yaml"
Task: "Create PodDisruptionBudget template in charts/deltaflow/templates/pdb-backend.yaml"
Task: "Create Ingress template in charts/deltaflow/templates/ingress.yaml"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)
1. Complete Phase 1: Setup (`T001`)
2. Complete Phase 2: Foundational (`T002`–`T005`)
3. Complete Phase 3: User Story 1 (`T006`–`T010`)
4. **STOP and VALIDATE**: Test `DatabaseRoutingIntegrationTest` independently
5. Deploy/commit MVP increment with read-replica offloading active

### Incremental Delivery
1. **MVP Increment**: User Story 1 establishes intelligent PostgreSQL read/write split routing.
2. **Increment 2**: User Story 2 extends Redisson to enterprise Sentinel and Redis Cluster topologies.
3. **Increment 3**: User Story 3 packages DeltaFlow in a production-ready Kubernetes Helm chart.
4. **Final Verification**: Phase 6 validates multi-container harmonization and 100% green regression test pass.
