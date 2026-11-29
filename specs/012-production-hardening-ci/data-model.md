# Data Model & Configuration Schemas: Production Hardening, Frontend CI & Real-Time SSE Streaming

**Feature**: `012-production-hardening-ci`  
**Date**: 2026-11-29  
**Status**: Completed  

---

## 1. CI Workflow Schema (`.github/workflows/ci.yml`)

The GitHub Actions continuous integration workflow model coordinates parallel verification gates across backend (Java 21) and frontend (Node.js 20).

```mermaid
graph TD
    Trigger["Push / Pull Request (master, main)"] --> LintCompile["Job: lint-and-compile<br/>(Java 21 / Maven)"]
    Trigger --> FrontendBuild["Job: frontend-build<br/>(Node 20 / npm ci / build)"]
    LintCompile --> Tests["Job: test<br/>(Testcontainers 109 Tests)"]
    Tests --> Package["Job: package<br/>(Executable Fat JAR)"]
    
    subgraph ParallelGates ["Concurrent Verification Stage"]
        LintCompile
        FrontendBuild
    end
```

### 1.1 Job Definition: `frontend-build`

| Attribute | Type | Description |
| :--- | :--- | :--- |
| `name` | `string` | Display name: `Frontend Build & Typecheck` |
| `runs-on` | `string` | Target runner environment: `ubuntu-latest` |
| `node-version` | `string` | Node.js runtime: `'20'` |
| `cache` | `string` | Package manager cache: `'npm'` |
| `cache-dependency-path` | `string` | Lockfile path: `frontend/package-lock.json` |
| `working-directory` | `string` | Execution directory: `frontend` |
| `steps` | `array` | Sequence: Checkout $\rightarrow$ Setup Node $\rightarrow$ `npm ci` $\rightarrow$ `npm run build` |

---

## 2. Nginx Reverse Proxy Routing Schema (`frontend/nginx.conf`)

The Nginx configuration defines routing rules, upstream buffering policies, and persistent timeout parameters.

```mermaid
flowchart TD
    ClientReq["Incoming HTTP Request (:80)"] --> RouteMatch{"URI Path Match"}
    
    RouteMatch -->|"location = /api/v1/dashboard/stream"| SSERoute["SSE Streaming Upstream<br/>- proxy_buffering off<br/>- proxy_cache off<br/>- chunked_transfer on<br/>- proxy_read_timeout 86400s"]
    RouteMatch -->|"location /api/"| StandardAPIRoute["General REST Upstream<br/>- proxy_buffering on<br/>- gzip on<br/>- proxy_read_timeout 60s"]
    RouteMatch -->|"location /"| SPARoute["Static Asset / SPA<br/>- try_files $uri $uri/ /index.html"]
    
    SSERoute --> Backend["http://deltaflow-backend:8080"]
    StandardAPIRoute --> Backend
    SPARoute --> LocalDisk["/usr/share/nginx/html"]
```

### 2.1 Directive Matrix

| Directive | `/api/v1/dashboard/stream` | `/api/` (General REST) | `/` (Static SPA) |
| :--- | :--- | :--- | :--- |
| **Match Mode** | Exact (`=`) | Prefix (`/api/`) | Prefix (`/`) |
| **Target Upstream** | `http://deltaflow-backend:8080/api/v1/dashboard/stream` | `http://deltaflow-backend:8080/api/` | Local filesystem |
| **Buffering** | `off` | `on` (default) | N/A |
| **Caching** | `off` | Optional | Browser cache |
| **Chunked Transfer** | `on` | Automatic | N/A |
| **Read Timeout** | `86400s` (24h) | `60s` (default) | N/A |
| **Keep-Alive Header** | Cleared (`Connection ''`) | Inherited | N/A |

---

## 3. Spring Security & Rate Limiting Properties Schema (`application.yml`)

Hierarchical configuration model loaded during Spring Boot context initialization.

```yaml
deltaflow:
  security:
    enforce-auth: boolean
    jwt:
      secret: string (min 256 bits)
      expiration-seconds: long
    rate-limit:
      enabled: boolean
      default-rate: long
      default-burst: long
```

### 3.1 Field Specification

| Property Path | Env Variable Override | Type | Default Value | Description |
| :--- | :--- | :---: | :---: | :--- |
| `deltaflow.security.enforce-auth` | `DELTAFLOW_ENFORCE_AUTH` | `boolean` | `false` | When true, rejects unauthenticated requests with HTTP 401; when false, permissive test principal is assigned |
| `deltaflow.security.jwt.secret` | `DELTAFLOW_JWT_SECRET` | `string` | *(256-bit secret)* | HMAC-SHA256 signing key for operator tokens |
| `deltaflow.security.jwt.expiration-seconds` | `DELTAFLOW_JWT_EXPIRATION_SECONDS` | `long` | `3600` | Token validity lifespan (1 hour) |
| `deltaflow.security.rate-limit.enabled` | `DELTAFLOW_RATE_LIMIT_ENABLED` | `boolean` | `true` | Master toggle for Redisson distributed rate limiting |
| `deltaflow.security.rate-limit.default-rate` | `DELTAFLOW_RATE_LIMIT_DEFAULT_RATE` | `long` | `100` | Sustained requests allowed per second per tenant |
| `deltaflow.security.rate-limit.default-burst` | `DELTAFLOW_RATE_LIMIT_DEFAULT_BURST` | `long` | `200` | Maximum token bucket burst capacity per tenant |

---

## 4. Docker Compose Environment Mapping (`docker-compose.yml`)

Mapping between host environment and `deltaflow-backend` container environment.

```yaml
services:
  deltaflow-backend:
    environment:
      # Database & Messaging
      SPRING_DATASOURCE_URL: jdbc:postgresql://deltaflow-db:5432/${POSTGRES_DB:-deltaflow}
      REDIS_URL: redis://deltaflow-redis:6379
      SPRING_KAFKA_BOOTSTRAP_SERVERS: deltaflow-kafka:29092
      DELTAFLOW_KAFKA_ENABLED: "true"
      # Security & Rate Limiting
      DELTAFLOW_ENFORCE_AUTH: ${DELTAFLOW_ENFORCE_AUTH:-false}
      DELTAFLOW_JWT_SECRET: ${DELTAFLOW_JWT_SECRET:-deltaflow-super-secret-jwt-signing-key-for-operators-256bit}
      DELTAFLOW_RATE_LIMIT_ENABLED: ${DELTAFLOW_RATE_LIMIT_ENABLED:-true}
      DELTAFLOW_RATE_LIMIT_DEFAULT_RATE: ${DELTAFLOW_RATE_LIMIT_DEFAULT_RATE:-100}
      DELTAFLOW_RATE_LIMIT_DEFAULT_BURST: ${DELTAFLOW_RATE_LIMIT_DEFAULT_BURST:-200}
```
