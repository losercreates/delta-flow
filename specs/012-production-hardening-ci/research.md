# Research & Architectural Decisions: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Feature**: `012-production-hardening-ci`  
**Date**: 2026-11-29  
**Status**: Completed  

---

## 1. Decision 1: GitHub Actions Frontend CI Pipeline Architecture

### Context
DeltaFlow has a Java 21 Spring Boot backend and a React 18 / TypeScript frontend in `frontend/`. The existing CI workflow (`.github/workflows/ci.yml`) only handles Maven compilation, Testcontainers integration testing, and JAR packaging. Any TypeScript compiler error, missing type export, or lint regression in `frontend/` passes unnoticed until a manual build is triggered.

### Decision
Add a dedicated, parallel `frontend-build` job to `.github/workflows/ci.yml` that runs on `ubuntu-latest` with `node-version: 20`:
```yaml
frontend-build:
  name: Frontend Build & Typecheck
  runs-on: ubuntu-latest
  steps:
    - uses: actions/checkout@v4
    - uses: actions/setup-node@v4
      with:
        node-version: '20'
        cache: 'npm'
        cache-dependency-path: frontend/package-lock.json
    - name: Install Dependencies
      run: npm ci
      working-directory: frontend
    - name: Build & Typecheck SPA
      run: npm run build
      working-directory: frontend
```

### Rationale
- **Parallelism**: `frontend-build` runs concurrently with `lint-and-compile`, keeping total pipeline wall-clock time under 2 minutes.
- **Fail-Fast**: TypeScript compiler runs with `tsc --noEmit` as part of `npm run build` (`tsc && vite build`), catching any `noUnusedLocals`, broken imports, or missing props before pull requests merge.
- **Deterministic Caching**: Utilizing `actions/setup-node@v4` with `cache-dependency-path: frontend/package-lock.json` ensures sub-15s dependency installations on warm caches.

### Alternatives Considered
- *Sequential execution inside single job*: Slower pipeline turnaround by ~60 seconds and blends Java failure output with Node.js failure output.
- *Building frontend inside Maven with frontend-maven-plugin*: Couples Java and Node.js toolchains unnecessarily; contradicts standard GitHub Actions matrix practices.

---

## 2. Decision 2: Zero-Latency Nginx SSE Stream Configuration

### Context
The Operator Dashboard connects to `/api/v1/dashboard/stream` to receive real-time Server-Sent Events (SSE) detailing active sagas, circuit breaker states, and cluster leadership. When running behind Nginx (`frontend/nginx.conf`), default proxy buffering causes event chunks to accumulate in Nginx's internal buffer (4KB–8KB) rather than flushing immediately to the client.

### Decision
Define a specific, high-precedence location block in `frontend/nginx.conf` for the SSE streaming endpoint:
```nginx
# Dedicated reverse proxy for real-time Server-Sent Events (SSE) telemetry stream
location = /api/v1/dashboard/stream {
    proxy_pass http://deltaflow-backend:8080/api/v1/dashboard/stream;
    proxy_http_version 1.1;
    proxy_set_header Connection '';
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;

    # Disable all intermediate buffering and caching for instantaneous event dispatch
    proxy_buffering off;
    proxy_cache off;
    chunked_transfer_encoding on;

    # Extend timeouts to support long-lived persistent streaming sessions (24 hours)
    proxy_read_timeout 86400s;
    proxy_send_timeout 86400s;
}
```

### Rationale
- **Exact Match (`location =`)**: Highest directive precedence in Nginx, preventing standard `/api/` buffering rules from overriding streaming requirements.
- **`proxy_buffering off;`**: Forces Nginx to flush every HTTP chunk (heartbeat, saga state update) immediately to the browser socket as soon as Spring Boot writes it.
- **`proxy_set_header Connection '';`**: Clears the `Connection: close` header for HTTP/1.1 keep-alive persistence.
- **`proxy_read_timeout 86400s;`**: Prevents Nginx from severing idle streaming connections when no sagas are active.

### Alternatives Considered
- *Disabling buffering globally for all `/api/` endpoints*: Degrades performance for standard REST responses (large JSON queries, saga lists) that benefit from Nginx gzip and output buffering.

---

## 3. Decision 3: Spring Boot Centralized Security Configuration Schema

### Context
Milestone 11 added Spring Security 6 authentication (JWT + constant-time API key) and Redisson-backed token bucket rate limiting. While the code reads properties (`deltaflow.security.*`), `src/main/resources/application.yml` did not explicitly enumerate all properties, making it difficult for DevOps engineers to discover configuration options.

### Decision
Declare the full `deltaflow.security` configuration block in `src/main/resources/application.yml`:
```yaml
deltaflow:
  security:
    enforce-auth: ${DELTAFLOW_ENFORCE_AUTH:false}
    jwt:
      secret: ${DELTAFLOW_JWT_SECRET:deltaflow-super-secret-jwt-signing-key-for-operators-256bit}
      expiration-seconds: ${DELTAFLOW_JWT_EXPIRATION_SECONDS:3600}
    rate-limit:
      enabled: ${DELTAFLOW_RATE_LIMIT_ENABLED:true}
      default-rate: ${DELTAFLOW_RATE_LIMIT_DEFAULT_RATE:100}
      default-burst: ${DELTAFLOW_RATE_LIMIT_DEFAULT_BURST:200}
```

### Rationale
- **Discoverability**: Centralizes security toggles in YAML with self-documenting property keys.
- **12-Factor App Compatibility**: Every property accepts standard environment variable overrides (`DELTAFLOW_*`).
- **Backward Compatibility**: `enforce-auth` defaults to `false` so local development and Testcontainers integration tests run without requiring bearer tokens, while production Docker / K8s deployments can set `DELTAFLOW_ENFORCE_AUTH=true`.

---

## 4. Decision 4: Docker Compose Environment Variable Harmonization

### Context
The `docker-compose.yml` multi-container stack runs `deltaflow-backend`, `deltaflow-frontend`, PostgreSQL, Redis, Kafka, Jaeger, Prometheus, and Grafana.

### Decision
Add the security environment variables to `deltaflow-backend` in `docker-compose.yml`:
```yaml
      DELTAFLOW_ENFORCE_AUTH: ${DELTAFLOW_ENFORCE_AUTH:-false}
      DELTAFLOW_JWT_SECRET: ${DELTAFLOW_JWT_SECRET:-deltaflow-super-secret-jwt-signing-key-for-operators-256bit}
      DELTAFLOW_RATE_LIMIT_ENABLED: ${DELTAFLOW_RATE_LIMIT_ENABLED:-true}
      DELTAFLOW_RATE_LIMIT_DEFAULT_RATE: ${DELTAFLOW_RATE_LIMIT_DEFAULT_RATE:-100}
      DELTAFLOW_RATE_LIMIT_DEFAULT_BURST: ${DELTAFLOW_RATE_LIMIT_DEFAULT_BURST:-200}
```

### Rationale
Ensures seamless testing of security enforcement directly within the local container stack via `.env` or inline flags (`DELTAFLOW_ENFORCE_AUTH=true docker compose up`).
