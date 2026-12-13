# Security Policy

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `0.0.1-SNAPSHOT` (`master`) | Yes |

---

## Security Architecture Overview

DeltaFlow is designed for mission-critical financial workloads and incorporates defense-in-depth controls:

- **Dual-Mode Stateless Authentication**:
  - **Human Operators**: HMAC-SHA256 signed JWT Bearer tokens with configurable expiration (`DELTAFLOW_JWT_EXPIRATION_SECONDS`).
  - **Machine Clients**: Pre-shared `X-API-Key` credentials stored as SHA-256 hashes and verified in constant time.
- **Role-Based Access Control (RBAC)**:
  - Enforces `ROLE_ADMIN`, `ROLE_OPERATOR`, `ROLE_VIEWER`, and `ROLE_SERVICE` across API endpoints and the React Operator Console.
- **Four-Eyes (Dual-Control) Governance**:
  - When `DELTAFLOW_FOUR_EYES_ENABLED=true`, critical interventions (`FORCE_COMPENSATE`, `FORCE_RETRY`, bulk retention purges) require co-signing by two distinct `ROLE_ADMIN` principals (`initiator != approver`), with self-approval blocked (`403 Forbidden`).
- **Webhook Anti-Replay & HMAC Verification**:
  - Inbound saga webhooks validate `X-Webhook-Signature` (HMAC-SHA256) and `X-Webhook-Timestamp` freshness windows.
- **PCI-DSS Masking & Tamper-Evident Audit Trail**:
  - Audit exports mask sensitive PANs and redact credentials, chaining records via `SHA256(previousHash + eventData)`.

---

## Production Hardening Checklist

Before deploying DeltaFlow to staging or production:
1. Set `DELTAFLOW_ENFORCE_AUTH=true`.
2. Replace default `DELTAFLOW_JWT_SECRET` and `DELTAFLOW_WEBHOOK_SECRET` with high-entropy secrets (minimum 256 bits) managed via Kubernetes Secrets or an external secret manager.
3. Enable `DELTAFLOW_FOUR_EYES_ENABLED=true` for dual-control operational governance.
4. Terminate TLS at your Ingress Controller or load balancer.

---

## Reporting a Vulnerability

If you discover a security vulnerability in DeltaFlow, please **do not** open a public GitHub issue. Instead, report it responsibly by contacting the repository maintainers directly with:
- A description of the vulnerability and its potential impact.
- Steps to reproduce or a minimal proof-of-concept.
- Any suggested remediation, if known.

We will acknowledge receipt promptly and work to validate and patch confirmed issues before public disclosure.
