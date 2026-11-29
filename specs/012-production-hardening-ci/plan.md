# Implementation Plan: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Branch**: `012-production-hardening-ci` | **Date**: 2026-11-29 | **Spec**: [spec.md](./spec.md)  
**Input**: Feature specification from `specs/012-production-hardening-ci/spec.md`  

---

## Summary

This feature hardens DeltaFlow's production pipeline and runtime communication. It introduces a parallel Node.js 20 build, lint, and typecheck job in GitHub Actions (`.github/workflows/ci.yml`) to automatically block frontend regressions on pull requests. It configures the Nginx reverse proxy (`frontend/nginx.conf`) with dedicated unbuffered routing (`proxy_buffering off;`, `chunked_transfer_encoding on;`, 24h timeouts) for `/api/v1/dashboard/stream` to guarantee zero-latency Server-Sent Events delivery. Additionally, it explicitly documents and declares all `deltaflow.security.*` properties in `src/main/resources/application.yml` with environment variable bindings and maps them into `docker-compose.yml`.

---

## Technical Context

**Language/Version**: Java 21 LTS (Temurin / OpenJDK), Node.js 20 LTS, TypeScript 5.5, Nginx 1.27  
**Primary Dependencies**: Spring Boot 3.3.5, Spring Security 6, JJWT 0.12.6, Redisson 3.37.0, React 18, Vite 5.4, Lucide React, Nginx Alpine  
**Storage**: PostgreSQL 16 (Relational state & WAL), Redis 7 (Distributed locking & rate limiting)  
**Testing**: Maven Surefire, Testcontainers (PostgreSQL, Redis, Kafka, Toxiproxy), Vite build typechecking (`tsc && vite build`)  
**Target Platform**: Linux containers (Docker Compose v2, GitHub Actions CI runners)  
**Project Type**: Multi-tier distributed financial system (Spring Boot backend + React SPA frontend + Nginx proxy)  
**Performance Goals**: SSE message delivery latency < 5ms through Nginx proxy; CI execution time < 3 minutes in parallel  
**Constraints**: Zero regression on existing 109 integration tests; zero downtime or dropped connections on persistent SSE stream  
**Scale/Scope**: Affects `.github/workflows/ci.yml`, `frontend/nginx.conf`, `src/main/resources/application.yml`, and `docker-compose.yml`  

---

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Check | Status | Verification Detail |
| :--- | :--- | :---: | :--- |
| **I. Zero Double-Spend** | Security and rate limit bindings must preserve the dual-stage idempotency gate. | **PASS** | `deltaflow.security.rate-limit` enforces token bucket capacity before transaction execution; `application.yml` explicitly binds these controls without touching database locking. |
| **II. Backward Compensation** | Streaming or proxy alterations must not interfere with saga rollback or zombie fencing. | **PASS** | Nginx SSE buffering changes only affect operator read-side telemetry, with no impact on saga WAL engine or compensation protocols. |
| **III. Compile-Time Exhaustion** | Frontend type safety and CI pipelines must enforce strict compilation gates. | **PASS** | GitHub Actions `frontend-build` job runs `npm run build` (`tsc && vite build`) with `noUnusedLocals: true`, guaranteeing 100% type exhaustion. |
| **IV. TDD & Testcontainers** | All existing 109+ Testcontainers integration tests must continue to pass 100% green. | **PASS** | `enforce-auth` defaults to `false` preserving legacy test suites; security integration tests explicitly verify 401, 403, and 429 behaviors. |
| **V. Immutable Audit Trail** | Property exposure must maintain PCI-DSS masking and audit event logging. | **PASS** | Audit logging and masked export endpoints remain unchanged and fully configured. |

---

## Project Structure

### Documentation (this feature)

```text
specs/012-production-hardening-ci/
├── spec.md              # Feature specification
├── plan.md              # Implementation plan (this file)
├── research.md          # Architectural research & decisions
├── data-model.md        # Configuration & routing schemas
├── quickstart.md        # Validation scenarios
├── contracts/           # Interfaces and contracts
│   ├── ci-workflow-spec.yaml
│   ├── nginx-routing-spec.conf
│   └── security-config-spec.yaml
└── checklists/
    └── requirements.md  # Quality validation checklist
```

### Source Code Impact Areas

```text
.github/
└── workflows/
    └── ci.yml                            # Add frontend-build parallel job (Node 20)

frontend/
└── nginx.conf                            # Add unbuffered /api/v1/dashboard/stream location block

src/main/resources/
└── application.yml                       # Declare deltaflow.security.* properties & env bindings

docker-compose.yml                        # Add DELTAFLOW_* security env vars to deltaflow-backend
```

---

## Complexity Tracking

*No constitutional violations or unjustified complexity introduced.*
