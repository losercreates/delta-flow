# Quickstart Validation Guide: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Feature**: `012-production-hardening-ci`  
**Date**: 2026-11-29  

This guide provides runnable scenarios to verify frontend CI automation, unbuffered Nginx SSE streaming, and centralized security property overrides.

---

## Prerequisites

- **Java**: OpenJDK 21 LTS (`java -version`)
- **Maven**: 3.9+ (`mvn -version`)
- **Node.js**: 20+ and npm 10+ (`node -v && npm -v`)
- **Docker**: Docker Engine & Docker Compose v2 (`docker compose version`)

---

## Scenario 1: Validate Frontend CI Build Locally

Verify that the frontend builds cleanly without TypeScript or lint errors.

```bash
cd frontend
npm ci
npm run build
```

**Expected Outcome**:
- Output displays `✓ built in X.XXs` with `dist/index.html` and bundled JS/CSS assets.
- Exit code is 0 (clean build).

---

## Scenario 2: Validate GitHub Actions CI Workflow Syntax

Verify that `.github/workflows/ci.yml` is syntactically valid YAML and defines both parallel build paths.

```bash
python3 -c "
import yaml
with open('.github/workflows/ci.yml') as f:
    wf = yaml.safe_load(f)
assert 'frontend-build' in wf['jobs'], 'Missing frontend-build job'
assert 'lint-and-compile' in wf['jobs'], 'Missing lint-and-compile job'
print('CI workflow syntax valid. Parallel jobs registered:', list(wf['jobs'].keys()))
"
```

**Expected Outcome**:
```text
CI workflow syntax valid. Parallel jobs registered: ['lint-and-compile', 'frontend-build', 'test', 'package']
```

---

## Scenario 3: Validate Nginx Configuration & Real-Time SSE Stream Routing

Validate the Nginx reverse proxy syntax and test unbuffered streaming.

```bash
# 1. Test Nginx syntax using Docker Nginx container
docker run --rm --add-host deltaflow-backend:127.0.0.1 -v $(pwd)/frontend/nginx.conf:/etc/nginx/conf.d/default.conf:ro nginx:1.27-alpine nginx -t

# 2. Build and start production stack
docker compose build deltaflow-backend deltaflow-frontend
docker compose up -d deltaflow-backend deltaflow-frontend deltaflow-redis deltaflow-db

# 3. Stream Server-Sent Events via Nginx without buffering
curl -N -v http://localhost:3000/api/v1/dashboard/stream
```

**Expected Outcome**:
- Nginx syntax test outputs `nginx: configuration file /etc/nginx/nginx.conf test is successful`.
- The `curl` command receives individual SSE events (`event: heartbeat`, etc.) immediately with chunked transfer encoding (`Transfer-Encoding: chunked`) and no buffer lag.

---

## Scenario 4: Validate Dynamic Security Property Overrides

Verify that `deltaflow.security.*` properties in `application.yml` respect environment variable overrides.

```bash
# Run backend with custom security environment variables
export DELTAFLOW_ENFORCE_AUTH=true
export DELTAFLOW_RATE_LIMIT_DEFAULT_RATE=500
export DELTAFLOW_RATE_LIMIT_DEFAULT_BURST=1000

mvn test -Dtest=TenantRateLimitingIntegrationTest -B
```

**Expected Outcome**:
- Tests pass, verifying that rate limiter and authentication filters read the overridden environment variables.

---

## Scenario 5: Full Regression Test Suite

Run the full end-to-end integration test suite to guarantee zero regression across all 11 existing milestones.

```bash
mvn test -B
```

**Expected Outcome**:
- `[INFO] BUILD SUCCESS` with all 109+ tests passing (100% green).
