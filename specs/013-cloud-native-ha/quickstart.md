# Quickstart Validation Guide: Cloud-Native Scale & High Availability

**Feature**: `013-cloud-native-ha`  
**Date**: 2026-11-30  

This guide provides runnable validation scenarios to verify PostgreSQL read/write split routing, multi-topology Redis clustering, and the Kubernetes Helm chart.

---

## Prerequisites

- **Java**: OpenJDK 21 LTS (`java -version`)
- **Maven**: 3.8+ (`mvn -version`)
- **Docker**: Docker Engine & Compose v2 (`docker compose version`)
- **Helm**: Helm v3 CLI (`helm version`)

---

## Scenario 1: Validate Database Read/Write Split Routing via Testcontainers

Verify that write operations target the primary PostgreSQL container while `@Transactional(readOnly = true)` operations target the replica PostgreSQL container.

```bash
mvn test -Dtest=DatabaseRoutingIntegrationTest -B
```

**Expected Outcome**:
- Both primary and replica Testcontainers spin up.
- Insertion/mutation tests commit to the primary instance.
- Read queries return seeded replica data without opening connections on the primary.
- Tests pass (`BUILD SUCCESS`).

---

## Scenario 2: Validate Multi-Topology Redis Configuration

Verify that `RedissonConfig` correctly constructs client instances for `STANDALONE`, `SENTINEL`, and `CLUSTER` topologies.

```bash
mvn test -Dtest=RedisTopologyConfigurationTest -B
```

**Expected Outcome**:
- Tests pass, validating that sentinel nodes, master names, cluster endpoints, and scan intervals are properly bound into Redisson configuration models.

---

## Scenario 3: Validate Kubernetes Helm Chart (`charts/deltaflow`)

Verify the Helm chart syntax, template rendering, and Kubernetes resource schema.

```bash
# 0. Automated chart validation (uses local helm or alpine/helm container)
bash scripts/validate-helm-chart.sh

# 1. Lint Helm chart directly (if helm CLI is installed locally)
helm lint charts/deltaflow

# 2. Render templates and verify output
helm template deltaflow charts/deltaflow \
  --set backend.autoscaling.enabled=true \
  --set ingress.enabled=true \
  > /tmp/deltaflow-rendered.yaml

# 3. Verify key manifests are present in rendered output
grep -E "(HorizontalPodAutoscaler|PodDisruptionBudget|Deployment|Ingress)" /tmp/deltaflow-rendered.yaml
```

**Expected Outcome**:
- `1 chart(s) linted, 0 chart(s) failed` with 0 errors.
- Rendered manifests contain backend Deployment, frontend Deployment, HPA, PDB, and Ingress with unbuffered SSE annotations.

---

## Scenario 4: Test Helm Installation in Local Kubernetes (Kind / Minikube)

Verify live chart deployment to a local Kubernetes cluster.

```bash
# Install or upgrade DeltaFlow release in 'deltaflow' namespace
helm upgrade --install deltaflow charts/deltaflow \
  --namespace deltaflow \
  --create-namespace \
  --set backend.replicaCount=2 \
  --set frontend.replicaCount=2

# Check pod and HPA status
kubectl get pods,hpa,pdb,svc,ingress -n deltaflow
```

**Expected Outcome**:
- Backend and frontend pods enter `Running` state and pass liveness/readiness probes.
- HPA and PDB report active status.

---

## Scenario 5: Full Regression Test Suite

Run the full end-to-end integration test suite to guarantee zero regression across all 12 existing milestones.

```bash
mvn test -B
```

**Expected Outcome**:
- `[INFO] BUILD SUCCESS` with all 109+ tests passing (100% green).
