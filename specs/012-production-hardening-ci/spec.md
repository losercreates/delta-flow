# Feature Specification: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Feature Branch**: `012-production-hardening-ci`  
**Created**: 2026-11-29  
**Status**: Draft  
**Input**: User description: "Production Hardening, Frontend CI & Real-Time SSE Streaming: Elevate DeltaFlow's production readiness with automated frontend CI validation, Nginx real-time stream optimization, and comprehensive security configuration bindings. Update GitHub Actions (.github/workflows/ci.yml) to add a parallel Node.js 20 build, lint, and typecheck job alongside Java Maven so frontend regressions are caught automatically on pull requests. Configure Nginx reverse proxy (frontend/nginx.conf) with a dedicated location block for /api/v1/dashboard/stream with proxy_buffering off, proxy_cache off, chunked_transfer_encoding on, and extended read timeouts to ensure zero-latency Server-Sent Events delivery without intermediate buffering. Explicitly document and declare all deltaflow.security configuration properties in application.yml (enforce-auth, jwt secret and expiration, rate-limit burst thresholds and rates) with environment variable overrides and sensible defaults, verified through complete CI validation and Docker Compose stack testing."

---

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Automated Frontend CI Pipeline & Pull Request Quality Gate (Priority: P1)

As a DevOps engineer and core contributor to DeltaFlow, I want the continuous integration pipeline to automatically validate the frontend TypeScript codebase, enforce linting rules, and verify production asset bundling on every push and pull request, so that frontend syntax errors, type regressions, or broken bundle dependencies are blocked before merging to master.

**Why this priority**:
Currently, the GitHub Actions workflow (`.github/workflows/ci.yml`) only compiles and tests the Java backend. Frontend TypeScript regressions (such as unused variables under `noUnusedLocals: true`, broken imports, or JSX syntax errors) can be merged silently unless manually verified locally. Establishing automated CI gates for the frontend is essential for production deployment stability.

**Independent Test**:
Can be fully tested by submitting a pull request or pushing a branch with a deliberate TypeScript type error or unused variable in `frontend/src/` and observing that the GitHub Actions `frontend-build` job fails immediately. In contrast, clean code passes both Java and Node.js workflows.

**Acceptance Scenarios**:
1. **Given** a commit with valid TypeScript code and clean dependencies, **When** pushed to `master` or a pull request is opened, **Then** the CI workflow executes a `frontend-build` job using Node.js 20, runs `npm ci` and `npm run build`, and succeeds.
2. **Given** a commit containing a TypeScript type error or unused variable violating `noUnusedLocals`, **When** the CI workflow runs, **Then** the `frontend-build` job fails and blocks PR merging with clear compiler diagnostic logs.
3. **Given** the CI pipeline execution, **When** both `lint-and-compile` (backend) and `frontend-build` run, **Then** they execute in parallel on separate runners to minimize total pipeline turnaround time.

---

### User Story 2 - Zero-Latency Unbuffered Real-Time SSE Streaming in Nginx (Priority: P1)

As a financial operations lead monitoring live transfer sagas on the DeltaFlow Operator Dashboard, I want Server-Sent Events (SSE) telemetry data from `/api/v1/dashboard/stream` to stream instantly through the Nginx reverse proxy without intermediate buffering or delayed batch flushes, so that cluster node status, circuit breaker transitions, and active saga progression are reflected in real time.

**Why this priority**:
In default Nginx configurations, `proxy_buffering on` buffers chunked HTTP responses until internal buffer thresholds (e.g. 4KB/8KB) are filled. For low-volume or periodic heartbeat events, this causes visible UI lags, stale telemetry metrics, and delayed alerts during active chaos injection or broker outages.

**Independent Test**:
Can be fully tested by launching the multi-container Docker Compose stack (`deltaflow-frontend` + `deltaflow-backend`) and connecting a browser or curl client to `http://localhost:3000/api/v1/dashboard/stream`. Verify that individual SSE message chunks (`event: heartbeat`, `event: saga-update`) arrive immediately as they are emitted by the backend with no buffering delay, and that connections remain open without premature timeout.

**Acceptance Scenarios**:
1. **Given** the production Nginx reverse proxy container, **When** a client connects to `/api/v1/dashboard/stream`, **Then** Nginx passes the stream through with `proxy_buffering off`, `proxy_cache off`, and `chunked_transfer_encoding on`.
2. **Given** an open SSE telemetry stream connection, **When** no message is emitted for several minutes, **Then** the connection remains active due to extended proxy timeouts (`proxy_read_timeout 24h`, `proxy_send_timeout 24h`) without being dropped by Nginx.
3. **Given** standard REST endpoints (`/api/v1/dashboard/sagas`, `/api/v1/chaos/status`), **When** requests are routed through Nginx, **Then** standard proxy buffering and gzip compression remain active for high-throughput payload delivery.

---

### User Story 3 - Production Security Configuration & Environment Bindings (Priority: P2)

As a platform engineer deploying DeltaFlow to Kubernetes or containerized environments, I want all enterprise security, JWT authentication, and distributed rate limiting parameters to be centrally declared in `application.yml` with sensible defaults and environment variable overrides, so that security posture and rate thresholds can be configured dynamically without code changes or container rebuilds.

**Why this priority**:
Milestone 11 introduced dual-mode authentication, RBAC, and Redisson-backed distributed rate limiting. While the Java components support Spring property injection, having every property explicitly documented in `application.yml` and bound in `docker-compose.yml` ensures transparent configuration management and prevents accidental insecure defaults in production.

**Independent Test**:
Can be fully tested by launching the application with custom environment variables (e.g., `DELTAFLOW_ENFORCE_AUTH=true`, `DELTAFLOW_RATE_LIMIT_BURST=500`, `DELTAFLOW_JWT_EXPIRATION=7200`) and verifying via Actuator `/actuator/env` or API request headers that the runtime strictly adopts the configured environment parameters.

**Acceptance Scenarios**:
1. **Given** `application.yml`, **When** inspected by a DevOps engineer, **Then** all security properties under `deltaflow.security.*` (`enforce-auth`, `jwt.secret`, `jwt.expiration-seconds`, `rate-limit.enabled`, `rate-limit.default-rate`, `rate-limit.default-burst`) are explicitly defined with descriptive comments and environment variable bindings.
2. **Given** the `docker-compose.yml` orchestration file, **When** `deltaflow-backend` is started, **Then** standard security environment variables are mapped to allow seamless toggling between permissive test mode and strict enterprise enforcement.
3. **Given** default test profiles, **When** integration tests run, **Then** `deltaflow.security.enforce-auth` defaults to `false` ensuring zero regression for existing suite while remaining 100% enforceable via configuration in staging and production.

---

## Edge Cases

- **Slow Network / Client Disconnect on SSE**: If an operator closes their browser tab or experiences network interruption during SSE streaming, Nginx and Spring Boot must terminate the underlying async emitter cleanly without leaking socket descriptors or filling logs with broken-pipe stack traces.
- **Node.js Package Cache Invalidation**: If `package-lock.json` changes in `frontend/`, the GitHub Actions cache must automatically invalidate and perform a clean `npm ci` install to prevent stale dependency builds.
- **Malformed Environment Variable Overrides**: If a non-numeric string is provided for `DELTAFLOW_RATE_LIMIT_DEFAULT_RATE`, the application must fail fast during Spring Boot context initialization with a clear property validation error.

---

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The CI workflow (`.github/workflows/ci.yml`) MUST define a dedicated `frontend-build` job that triggers on all pull requests and pushes to `master` and `main`.
- **FR-002**: The `frontend-build` job MUST execute using Node.js 20 LTS, install dependencies deterministically via `npm ci`, and compile production assets via `npm run build`.
- **FR-003**: The CI workflow MUST fail if TypeScript typecheck or compilation fails in the `frontend/` directory, preventing defective frontend builds from being merged.
- **FR-004**: The Nginx configuration (`frontend/nginx.conf`) MUST provide an explicit location block for `/api/v1/dashboard/stream` configuring `proxy_buffering off;`, `proxy_cache off;`, and `chunked_transfer_encoding on;`.
- **FR-005**: The Nginx configuration MUST set `proxy_read_timeout` and `proxy_send_timeout` to at least 24 hours (86,400 seconds) for the SSE stream endpoint to support long-lived operator sessions.
- **FR-006**: General REST endpoints under `/api/` in `nginx.conf` MUST continue to support standard reverse proxy headers (`Host`, `X-Real-IP`, `X-Forwarded-For`, `X-Forwarded-Proto`) and HTTP/1.1 keep-alives.
- **FR-007**: The core configuration file `src/main/resources/application.yml` MUST explicitly declare all `deltaflow.security` properties including:
  - `deltaflow.security.enforce-auth` mapped to `${DELTAFLOW_ENFORCE_AUTH:false}`
  - `deltaflow.security.jwt.secret` mapped to `${DELTAFLOW_JWT_SECRET:...}`
  - `deltaflow.security.jwt.expiration-seconds` mapped to `${DELTAFLOW_JWT_EXPIRATION_SECONDS:3600}`
  - `deltaflow.security.rate-limit.enabled` mapped to `${DELTAFLOW_RATE_LIMIT_ENABLED:true}`
  - `deltaflow.security.rate-limit.default-rate` mapped to `${DELTAFLOW_RATE_LIMIT_DEFAULT_RATE:100}`
  - `deltaflow.security.rate-limit.default-burst` mapped to `${DELTAFLOW_RATE_LIMIT_DEFAULT_BURST:200}`
- **FR-008**: The `docker-compose.yml` backend service definition MUST expose environment variable overrides for `DELTAFLOW_ENFORCE_AUTH`, `DELTAFLOW_JWT_SECRET`, and `DELTAFLOW_RATE_LIMIT_ENABLED`.
- **FR-009**: All existing 109+ integration tests MUST continue to pass with 100% green status under the default test profile.
- **FR-010**: The multi-container Docker Compose stack (`deltaflow-backend` and `deltaflow-frontend`) MUST build and start cleanly with all healthchecks passing.

---

### Key Entities & Configuration Structures

- **CI Pipeline Definition (`.github/workflows/ci.yml`)**:
  - `lint-and-compile`: Java 21 backend build job.
  - `frontend-build`: Node.js 20 frontend verification job (parallel).
  - `test`: Testcontainers integration suite (depends on backend compile).
  - `package`: Executable fat JAR archiver.
- **Nginx Ingress Router (`frontend/nginx.conf`)**:
  - `location /`: SPA routing with `try_files $uri $uri/ /index.html`.
  - `location /api/v1/dashboard/stream`: Unbuffered, long-lived Server-Sent Events reverse proxy.
  - `location /api/`: General REST API proxy to backend port 8080.
- **Security Configuration Schema (`application.yml`)**:
  - `deltaflow.security`: Central namespace for authentication enforcement, token expiration, cryptographic secrets, and distributed rate limits.

---

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: CI pipeline validates both Java backend and TypeScript frontend in parallel within 3 minutes total run time on standard GitHub Actions runners.
- **SC-002**: 100% of TypeScript compilation errors, missing types, or lint regressions in `frontend/` trigger an immediate non-zero exit code in CI.
- **SC-003**: Server-Sent Events emitted by the backend at `/api/v1/dashboard/stream` arrive at the browser client with latency under 5ms through Nginx without buffer accumulation.
- **SC-004**: Long-running SSE dashboard connections remain open continuously for at least 60 minutes without being dropped by Nginx timeout policies.
- **SC-005**: All security and rate-limiting properties can be configured at container runtime via environment variables without modifying `application.yml` or rebuilding container images.

---

## Assumptions

- Node.js 20 is the designated LTS runtime for frontend compilation and build steps.
- The React application communicates with the backend through relative `/api/` paths, allowing Nginx to serve as the single entry point on port 80/3000 avoiding CORS in containerized deployments.
- The default value of `deltaflow.security.enforce-auth=false` is preserved for local and test executions to ensure backward compatibility with integration tests that do not supply bearer tokens.
