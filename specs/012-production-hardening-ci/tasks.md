# Tasks: Production Hardening, Frontend CI & Real-Time SSE Streaming
# Tasks: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Input**: Design documents from `/specs/012-production-hardening-ci/`
**Prerequisites**: [plan.md](./plan.md) (required), [spec.md](./spec.md) (required), [research.md](./research.md), [data-model.md](./data-model.md), [contracts/](./contracts/)

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `- [ ] [TaskID] [P?] [Story?] Description with file path`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., [US1], [US2], [US3])
- Exact file paths are specified for every task

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Verify local developer toolchain and environment prerequisites.

- [X] T001 Verify local toolchain readiness (Node.js 20+, npm 10+, Java 21 Temurin, Maven 3.9+, Docker Compose v2) in workspace environment

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core infrastructure that MUST be complete before any user story can be implemented.

*No blocking foundational tasks required. Baseline multi-tier infrastructure, Testcontainers suite, Spring Security 6 authentication, and React SPA are fully established from Milestones 1–11.*

---

## Phase 3: User Story 1 - Automated Frontend CI Pipeline & Pull Request Quality Gate (Priority: P1) 🎯 MVP

**Goal**: Automatically validate the frontend TypeScript codebase, enforce linting rules, and verify production asset bundling on every push and pull request via GitHub Actions.

**Independent Test**: Trigger or simulate the CI workflow with a valid build and a deliberate TypeScript/lint violation in `frontend/src/` to confirm that `frontend-build` fails fast on regressions and passes on clean builds.

### Tests for User Story 1

- [X] T002 [P] [US1] Create CI workflow validation script in `scripts/validate-ci-workflow.py` to verify YAML syntax and validate that `frontend-build` runs in parallel with `lint-and-compile` per `specs/012-production-hardening-ci/contracts/ci-workflow-spec.yaml`

### Implementation for User Story 1

- [X] T003 [P] [US1] Update GitHub Actions workflow in `.github/workflows/ci.yml` adding parallel `frontend-build` job with `node-version: '20'`, `cache: 'npm'`, `cache-dependency-path: frontend/package-lock.json`, `working-directory: frontend`, `npm ci`, and `npm run build`
- [X] T004 [US1] Execute CI workflow verification script via `python3 scripts/validate-ci-workflow.py` to confirm schema validity and job execution graph

**Checkpoint**: At this point, User Story 1 is fully functional and independently verified.

---

## Phase 4: User Story 2 - Zero-Latency Unbuffered Real-Time SSE Streaming in Nginx (Priority: P1)

**Goal**: Configure Nginx reverse proxy with a dedicated unbuffered route for `/api/v1/dashboard/stream` ensuring instantaneous Server-Sent Events delivery without intermediate buffer lag.

**Independent Test**: Verify Nginx configuration syntax via Docker (`nginx -t`) and validate that SSE events flush immediately with `Transfer-Encoding: chunked` and persistent timeouts.

### Tests for User Story 2

- [X] T005 [P] [US2] Create Nginx configuration verification script in `scripts/validate-nginx-conf.sh` checking exact match `location = /api/v1/dashboard/stream`, `proxy_buffering off;`, `proxy_cache off;`, `chunked_transfer_encoding on;`, and `proxy_read_timeout 86400s;` per `specs/012-production-hardening-ci/contracts/nginx-routing-spec.conf`

### Implementation for User Story 2

- [X] T006 [P] [US2] Update reverse proxy routing in `frontend/nginx.conf` adding dedicated `location = /api/v1/dashboard/stream` with `proxy_buffering off;`, `proxy_cache off;`, `chunked_transfer_encoding on;`, `proxy_read_timeout 86400s;`, and `proxy_send_timeout 86400s;`
- [X] T007 [US2] Execute Nginx configuration verification script via `bash scripts/validate-nginx-conf.sh` to validate syntax and streaming directives

**Checkpoint**: At this point, User Stories 1 AND 2 are both functional and testable independently.

---

## Phase 5: User Story 3 - Production Security Configuration & Environment Bindings (Priority: P2)

**Goal**: Centralize and explicitly declare all `deltaflow.security.*` properties in `application.yml` with sensible defaults and environment variable bindings, and map them in `docker-compose.yml`.

**Independent Test**: Run Spring Boot tests and inspect configuration loading with custom environment overrides (`DELTAFLOW_ENFORCE_AUTH=true`, `DELTAFLOW_RATE_LIMIT_DEFAULT_RATE=500`, `DELTAFLOW_RATE_LIMIT_DEFAULT_BURST=1000`) to confirm runtime adoption.

### Implementation for User Story 3

- [X] T008 [P] [US3] Update `src/main/resources/application.yml` explicitly documenting all `deltaflow.security.*` properties with constraints: `enforce-auth: ${DELTAFLOW_ENFORCE_AUTH:false}` (`boolean`), `jwt.secret: ${DELTAFLOW_JWT_SECRET:deltaflow-super-secret-jwt-signing-key-for-operators-256bit}` (`string`, min 256 bits), `jwt.expiration-seconds: ${DELTAFLOW_JWT_EXPIRATION_SECONDS:3600}` (`long`), `rate-limit.enabled: ${DELTAFLOW_RATE_LIMIT_ENABLED:true}` (`boolean`), `rate-limit.default-rate: ${DELTAFLOW_RATE_LIMIT_DEFAULT_RATE:100}` (`long`), `rate-limit.default-burst: ${DELTAFLOW_RATE_LIMIT_DEFAULT_BURST:200}` (`long`) per `specs/012-production-hardening-ci/contracts/security-config-spec.yaml`
- [X] T009 [P] [US3] Update `docker-compose.yml` adding `DELTAFLOW_ENFORCE_AUTH`, `DELTAFLOW_JWT_SECRET`, `DELTAFLOW_RATE_LIMIT_ENABLED`, `DELTAFLOW_RATE_LIMIT_DEFAULT_RATE`, and `DELTAFLOW_RATE_LIMIT_DEFAULT_BURST` environment variable bindings under `deltaflow-backend` service
- [X] T010 [US3] Verify dynamic security property overrides by executing rate limiting integration test `mvn test -Dtest=TenantRateLimitingIntegrationTest -B` with environment variable overrides

**Checkpoint**: All three user stories are complete, independently functional, and verified.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: End-to-end regression testing, production asset build verification, and quickstart validation.

- [X] T011 [P] Execute local frontend production build `npm run build` in `frontend/` to confirm zero TypeScript compilation or lint errors under `noUnusedLocals: true`
- [X] T012 Execute full backend regression test suite `mvn test -B` verifying zero regression across all 109 Testcontainers integration tests
- [X] T013 Run quickstart validation scenarios 1 through 5 per `specs/012-production-hardening-ci/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

```mermaid
flowchart TD
    Setup["Phase 1: Setup (T001)"] --> US1["Phase 3: US1 - Frontend CI Pipeline (T002-T004)"]
    Setup --> US2["Phase 4: US2 - Nginx SSE Streaming (T005-T007)"]
    Setup --> US3["Phase 5: US3 - Security Config Bindings (T008-T010)"]
    US1 --> Polish["Phase 6: Polish & Full Verification (T011-T013)"]
    US2 --> Polish
    US3 --> Polish
```

- **Setup (Phase 1)**: Can start immediately.
- **Foundational (Phase 2)**: Baseline satisfied from Milestones 1–11.
- **User Stories (Phases 3, 4, 5)**: Independent of each other (touch separate files: `.github/workflows/ci.yml`, `frontend/nginx.conf`, and `src/main/resources/application.yml` + `docker-compose.yml`). Can execute in parallel or sequentially (US1 → US2 → US3).
- **Polish (Phase 6)**: Depends on completion of Phases 3, 4, and 5.

### User Story Dependencies

- **User Story 1 (P1)**: Touches `.github/workflows/ci.yml` and `scripts/validate-ci-workflow.py`. No dependencies on US2 or US3.
- **User Story 2 (P1)**: Touches `frontend/nginx.conf` and `scripts/validate-nginx-conf.sh`. No dependencies on US1 or US3.
- **User Story 3 (P2)**: Touches `src/main/resources/application.yml` and `docker-compose.yml`. No dependencies on US1 or US2.

---

## Parallel Execution Opportunities

### User Story 1
```bash
# Launch test validator creation and CI workflow update in parallel:
Task: "Create CI workflow validation script in scripts/validate-ci-workflow.py"
Task: "Update GitHub Actions workflow in .github/workflows/ci.yml"
```

### User Story 2
```bash
# Launch Nginx validation script and nginx.conf update in parallel:
Task: "Create Nginx configuration verification script in scripts/validate-nginx-conf.sh"
Task: "Update reverse proxy routing in frontend/nginx.conf"
```

### User Story 3
```bash
# Launch application.yml and docker-compose.yml updates in parallel:
Task: "Update src/main/resources/application.yml explicitly documenting all deltaflow.security.* properties"
Task: "Update docker-compose.yml adding DELTAFLOW_* environment variable bindings"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)
1. Complete Phase 1: Setup (`T001`)
2. Complete Phase 3: User Story 1 (`T002`, `T003`, `T004`)
3. Validate CI workflow YAML and job matrix locally
4. Deploy / push PR with confidence in frontend verification

### Incremental Delivery
1. **MVP Increment**: User Story 1 established automated frontend CI.
2. **Increment 2**: User Story 2 delivers zero-latency SSE telemetry in Nginx.
3. **Increment 3**: User Story 3 exposes and binds all security and rate-limiting properties.
4. **Final Verification**: Phase 6 runs full 109 Testcontainers regression tests and production builds.
