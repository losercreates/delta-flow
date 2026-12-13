# Contributing to DeltaFlow

Thank you for your interest in contributing to DeltaFlow! We welcome bug reports, documentation improvements, and pull requests that uphold our financial correctness and distributed systems standards.

---

## Development Prerequisites

- **Java 21 LTS** (Temurin / OpenJDK)
- **Maven 3.9+**
- **Node.js 20 LTS** & **npm 10+**
- **Docker** & **Docker Compose v2** (required for Testcontainers integration tests and Helm/Nginx validation)

---

## Local Setup

1. **Clone the repository**:
   ```bash
   git clone https://github.com/losercreates/delta-flow.git
   cd delta-flow
   ```

2. **Run the full backend test suite**:
   ```bash
   mvn test -B
   ```
   All database, cache, and messaging tests execute against real containers via Testcontainers. Ensure your Docker daemon is running before executing `mvn test`.

3. **Verify the frontend**:
   ```bash
   cd frontend
   npm ci
   npm run build
   ```

---

## Engineering Standards

- **No Mocks for Infrastructure**: Persistence, distributed locking, and messaging behaviors must be verified against real Testcontainers (PostgreSQL, Redis, Redpanda, Toxiproxy).
- **Type Safety & Exhaustiveness**: Model state machines and dispatchers using Java 21 `sealed` interfaces, records, and exhaustive `switch` expressions without silent catch-all defaults.
- **Financial Invariants**: Any change touching idempotency, saga state transitions, or compensation must preserve SHA-256 payload verification, WAL-before-dispatch ordering, and monotonic fencing tokens.
- **Frontend Strictness**: TypeScript builds must pass `tsc && vite build` with `noUnusedLocals: true` and `strict: true`.
- **CI & Infrastructure Validation**: If modifying `.github/workflows/ci.yml`, `frontend/nginx.conf`, or `charts/deltaflow/`, run the corresponding validation scripts in `scripts/`:
  ```bash
  python3 scripts/validate-ci-workflow.py
  bash scripts/validate-nginx-conf.sh
  bash scripts/validate-helm-chart.sh
  ```

---

## Pull Request Process

1. Create a focused feature or fix branch from `master`.
2. Write or update Testcontainers integration tests covering your changes.
3. Ensure `mvn test -B` and `cd frontend && npm run build` pass with zero errors.
4. Use [Conventional Commits](https://www.conventionalcommits.org/) for commit messages (e.g., `feat(saga): ...`, `fix(security): ...`, `docs: ...`).
5. Open a pull request describing the problem, solution, and verification results.
