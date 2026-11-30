# Implementation Plan: Cloud-Native Scale & High Availability

**Branch**: `013-cloud-native-ha` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)  
**Input**: Feature specification from `specs/013-cloud-native-ha/spec.md`  

---

## Summary

This feature elevates DeltaFlow to cloud-native scale and high availability. It introduces intelligent PostgreSQL read/write split routing using Spring's `AbstractRoutingDataSource` and `LazyConnectionDataSourceProxy` to offload analytical and forensic queries to read replicas while guaranteeing all transactional saga WAL and lock mutations execute on the primary database. It extends Redisson configuration to dynamically support standalone, Redis Sentinel, and Redis Cluster deployment topologies via `deltaflow.redis.topology`. Furthermore, it introduces a production-grade Kubernetes Helm chart (`charts/deltaflow`) featuring Virtual Thread resource tuning, Horizontal Pod Autoscaling (HPA), PodDisruptionBudgets (PDB), and Ingress routing with unbuffered SSE streaming annotations, verified through comprehensive Testcontainers integration tests.

---

## Technical Context

**Language/Version**: Java 21 LTS (Temurin / OpenJDK), Node.js 20 LTS, Kubernetes 1.28+, Helm v3  
**Primary Dependencies**: Spring Boot 3.3.5, Spring Data JPA / Hibernate, Redisson 3.37.0, HikariCP, React 18, Vite 5.4, Ingress-Nginx  
**Storage**: PostgreSQL 16 (Primary & Read-Replica split routing), Redis 7 (Standalone, Sentinel, and Cluster topologies)  
**Testing**: Maven Surefire, Testcontainers (PostgreSQL, Redis, Kafka, Toxiproxy), Helm lint / template testing  
**Target Platform**: Linux containers (Docker Compose v2, Kubernetes via Helm chart)  
**Project Type**: Multi-tier distributed financial system & cloud-native control plane  
**Performance Goals**: Primary DB write pool saturation < 40% under burst read queries; Redis Sentinel failover < 3s; 0 dropped connections during rolling pod updates  
**Constraints**: Zero double-spend (Principle I), strict backward compensation (Principle II), compile-time exhaustion (Principle III), TDD with Testcontainers (Principle IV), immutable audit trail (Principle V), zero regression on 109 existing integration tests  
**Scale/Scope**: Affects database configuration, Redisson configuration, `application.yml`, `docker-compose.yml`, new Helm chart directory `charts/deltaflow/`, and new Testcontainers integration tests  

---

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Check | Status | Verification Detail |
| :--- | :--- | :---: | :--- |
| **I. Zero Double-Spend** | Read/write split routing must preserve the dual-stage idempotency gate on the primary database. | **PASS** | Write operations (`REQUIRES_NEW`, WAL intents, state updates, lock acquisitions) unconditionally route to `PRIMARY`. Only read-only queries with `@Transactional(readOnly = true)` evaluate to `REPLICA`. |
| **II. Backward Compensation** | Redis failover or replica routing must not disrupt monotonic fencing tokens or compensation rollbacks. | **PASS** | Monotonic fencing token validation and saga step compensation persist to PostgreSQL primary. Redis Sentinel automatic failover maintains distributed lock leases across nodes. |
| **III. Compile-Time Exhaustion** | Multi-topology Redis models must employ type-safe Java 21 enums and exhaustive pattern matching. | **PASS** | `RedisTopology` enum (`STANDALONE`, `SENTINEL`, `CLUSTER`) is resolved via exhaustive `switch` statements without catch-alls. |
| **IV. TDD & Testcontainers** | All database routing and Redis clustering behaviors must be verified against real Testcontainers without mocks. | **PASS** | `DatabaseRoutingIntegrationTest` and `RedisTopologyConfigurationTest` run against real containerized environments; all 109 existing tests continue to pass. |
| **V. Immutable Audit Trail** | Chained hash audit logs and PCI-DSS masked exports must remain tamper-evident across replicas. | **PASS** | Audit trail generation occurs on primary; read-replica queries verify chained SHA-256 hashes without modifying records. |

---

## Project Structure

### Documentation (this feature)

```text
specs/013-cloud-native-ha/
├── spec.md              # Feature specification
├── plan.md              # Implementation plan (this file)
├── research.md          # Architectural research & decisions
├── data-model.md        # Configuration & routing schemas
├── quickstart.md        # Validation scenarios
├── contracts/           # Interface contracts
│   ├── database-routing-spec.yaml
│   ├── redis-topology-spec.yaml
│   └── helm-chart-spec.yaml
└── checklists/
    └── requirements.md  # Quality validation checklist
```

### Source Code Impact Areas

```text
src/main/java/io/deltaflow/
├── common/
│   ├── datasource/
│   │   ├── DataSourceType.java               # PRIMARY, REPLICA enum
│   │   ├── ReplicationRoutingDataSource.java # AbstractRoutingDataSource implementation
│   │   ├── DatabaseRoutingProperties.java    # Configuration property binder
│   │   └── RoutingDataSourceConfig.java      # LazyConnectionDataSourceProxy configuration
│   └── redis/
│       ├── RedisTopology.java                # STANDALONE, SENTINEL, CLUSTER enum
│       ├── RedisProperties.java              # Configuration property binder
│       └── RedissonConfig.java               # Dynamic topology client factory
src/main/resources/
└── application.yml                           # Declare routing and redis topology defaults

charts/deltaflow/                             # Production Kubernetes Helm chart
├── Chart.yaml
├── values.yaml
├── .helmignore
└── templates/
    ├── _helpers.tpl
    ├── configmap.yaml
    ├── secret.yaml
    ├── deployment-backend.yaml
    ├── deployment-frontend.yaml
    ├── service-backend.yaml
    ├── service-frontend.yaml
    ├── ingress.yaml
    ├── hpa-backend.yaml
    └── pdb-backend.yaml

src/test/java/io/deltaflow/
├── common/
│   ├── datasource/
│   │   └── DatabaseRoutingIntegrationTest.java # Real dual-PG Testcontainers test
│   └── redis/
│       └── RedisTopologyConfigurationTest.java # Topology model verifier
```

---

## Complexity Tracking

*No constitutional violations or unjustified complexity introduced.*
