# Data Model & Configuration Schemas: Cloud-Native Scale & High Availability

**Feature**: `013-cloud-native-ha`  
**Date**: 2026-11-30  
**Status**: Completed  

---

## 1. Database Routing Architecture & Data Model

The database routing model decouples read-write transactional traffic from read-only analytical traffic using Spring's `AbstractRoutingDataSource` and `LazyConnectionDataSourceProxy`.

```mermaid
flowchart TD
    Client["Client Request"] --> Service["Transactional Service Layer"]
    Service --> RouterProxy["LazyConnectionDataSourceProxy"]
    RouterProxy --> Router["ReplicationRoutingDataSource<br/>(AbstractRoutingDataSource)"]
    
    Router --> CheckReadOnly{"isCurrentTransactionReadOnly()"}
    CheckReadOnly -->|false / default| PrimaryPool["Primary HikariCP Pool<br/>(Read-Write / WAL / Sagas)"]
    CheckReadOnly -->|true| ReplicaSelector{"Replicas Available?"}
    
    ReplicaSelector -->|Yes| ReplicaPool["Replica HikariCP Pool(s)<br/>(Read-Only / Forensics / Audit)"]
    ReplicaSelector -->|No / Down| PrimaryPool
    
    PrimaryPool --> PrimaryDB[(PostgreSQL Primary)]
    ReplicaPool --> ReplicaDB[(PostgreSQL Read Replica)]
    PrimaryDB -.->|"Streaming Replication"| ReplicaDB
```

### 1.1 Data Source Types (`DataSourceType`)

```java
public enum DataSourceType {
    PRIMARY,
    REPLICA
}
```

### 1.2 Configuration Properties Schema (`DatabaseRoutingProperties`)

```yaml
deltaflow:
  datasource:
    routing:
      enabled: boolean # default: true
    primary:
      url: string # JDBC URL for primary read-write database
      username: string
      password: string
      maximum-pool-size: integer # default: 20
      minimum-idle: integer # default: 5
    replicas:
      - url: string # JDBC URL for read replica instance 1
        username: string
        password: string
        maximum-pool-size: integer # default: 20
        minimum-idle: integer # default: 5
```

| Field | Type | Default | Description |
| :--- | :--- | :---: | :--- |
| `routing.enabled` | `boolean` | `true` | Master switch for read/write DataSource split routing |
| `primary.url` | `string` | `${SPRING_DATASOURCE_URL}` | JDBC URL targeting write primary database |
| `primary.maximum-pool-size` | `integer` | `20` | Maximum Hikari connections for write pool |
| `replicas` | `list` | `[]` | List of read-only replica connection definitions |
| `replicas[].url` | `string` | N/A | JDBC URL targeting read-only replica |
| `replicas[].maximum-pool-size` | `integer` | `20` | Maximum Hikari connections for replica pool |

---

## 2. Redis Multi-Topology Domain Model

DeltaFlow distributed coordination supports three distinct deployment topologies represented by `RedisTopology`.

```mermaid
stateDiagram-v2
    [*] --> Standalone: topology == STANDALONE
    [*] --> Sentinel: topology == SENTINEL
    [*] --> Cluster: topology == CLUSTER

    state Standalone {
        SingleNode: Single Redis Server endpoint
    }

    state Sentinel {
        MasterNode: Sentinel Master Node
        SentinelQuorum: 3+ Sentinels monitor & elect
        ReplicaNodes: Slaves auto-discovered
        MasterNode --> SentinelQuorum: Health Heartbeat
    }

    state Cluster {
        Shard1: Shard 1 (Slots 0 - 5460)
        Shard2: Shard 2 (Slots 5461 - 10922)
        Shard3: Shard 3 (Slots 10923 - 16383)
    }
```

### 2.1 Topology Enum (`RedisTopology`)

```java
public enum RedisTopology {
    STANDALONE,
    SENTINEL,
    CLUSTER;

    public static RedisTopology fromString(String value) {
        if (value == null || value.isBlank()) {
            return STANDALONE;
        }
        return switch (value.trim().toUpperCase()) {
            case "SENTINEL" -> SENTINEL;
            case "CLUSTER" -> CLUSTER;
            default -> STANDALONE;
        };
    }
}
```

### 2.2 Redis Configuration Schema (`RedisProperties`)

```yaml
deltaflow:
  redis:
    topology: string # STANDALONE | SENTINEL | CLUSTER
    address: string # Single server URL: redis://host:port
    password: string # Optional auth password
    sentinel:
      master-name: string # e.g. mymaster
      nodes: string # Comma-delimited: redis://s1:26379,redis://s2:26379,redis://s3:26379
      scan-interval-ms: integer # default: 2000
    cluster:
      nodes: string # Comma-delimited: redis://node1:7000,redis://node2:7001,redis://node3:7002
      scan-interval-ms: integer # default: 2000
```

| Field | Type | Default | Description |
| :--- | :--- | :---: | :--- |
| `topology` | `string` | `STANDALONE` | Topology mode: `STANDALONE`, `SENTINEL`, or `CLUSTER` |
| `address` | `string` | `redis://localhost:6379` | Single server URL used when topology is `STANDALONE` |
| `sentinel.master-name` | `string` | `mymaster` | Monitored master cluster name in Sentinel |
| `sentinel.nodes` | `string` | `""` | Comma-delimited sentinel node addresses |
| `sentinel.scan-interval-ms` | `integer` | `2000` | Sentinel master state poll interval |
| `cluster.nodes` | `string` | `""` | Comma-delimited cluster entry node addresses |
| `cluster.scan-interval-ms` | `integer` | `2000` | Cluster topology refresh scan interval |

---

## 3. Kubernetes Cloud-Native Helm Schema (`charts/deltaflow/values.yaml`)

Defines parameters for Kubernetes resources managed by the Helm chart.

```mermaid
graph TD
    Values["values.yaml"] --> BackendDep["Deployment: deltaflow-backend"]
    Values --> FrontendDep["Deployment: deltaflow-frontend"]
    Values --> Ingress["Ingress (SSE Unbuffered)"]
    Values --> HPA["HorizontalPodAutoscaler"]
    Values --> PDB["PodDisruptionBudget"]
    Values --> Secrets["Secret / ConfigMap"]
    
    BackendDep --> HPA
    BackendDep --> PDB
    BackendDep --> Secrets
    FrontendDep --> Secrets
    Ingress --> BackendDep
    Ingress --> FrontendDep
```

### 3.1 Helm Values Structure

```yaml
global:
  environment: production
  imagePullSecrets: []

backend:
  replicaCount: 2
  image:
    repository: deltaflow-backend
    tag: 0.0.1-SNAPSHOT
    pullPolicy: IfNotPresent
  service:
    type: ClusterIP
    port: 8080
  resources:
    requests:
      cpu: 500m
      memory: 1Gi
    limits:
      cpu: 2000m
      memory: 2Gi
  autoscaling:
    enabled: true
    minReplicas: 2
    maxReplicas: 10
    targetCPUUtilizationPercentage: 70
  disruptionBudget:
    enabled: true
    minAvailable: 1
  env:
    JAVA_TOOL_OPTIONS: "-XX:+UseG1GC -XX:MaxRAMPercentage=75.0"
    SPRING_PROFILES_ACTIVE: "prod"
    DELTAFLOW_REDIS_TOPOLOGY: "standalone"
    DELTAFLOW_ENFORCE_AUTH: "true"

frontend:
  replicaCount: 2
  image:
    repository: deltaflow-frontend
    tag: 0.1.0
    pullPolicy: IfNotPresent
  service:
    type: ClusterIP
    port: 80
  resources:
    requests:
      cpu: 100m
      memory: 128Mi
    limits:
      cpu: 500m
      memory: 256Mi

ingress:
  enabled: true
  className: nginx
  annotations:
    nginx.ingress.kubernetes.io/proxy-body-size: "10m"
  hosts:
    - host: deltaflow.example.com
      paths:
        - path: /
          pathType: Prefix
          service: frontend
        - path: /api/
          pathType: Prefix
          service: backend
        - path: /api/v1/dashboard/stream
          pathType: Exact
          service: backend
          annotations:
            nginx.ingress.kubernetes.io/proxy-buffering: "off"
            nginx.ingress.kubernetes.io/proxy-read-timeout: "86400"
            nginx.ingress.kubernetes.io/proxy-send-timeout: "86400"
```
