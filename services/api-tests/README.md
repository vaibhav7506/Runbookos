# RunbookOS REST Assured API Test Suite

Dedicated Java + REST Assured verification module covering RunbookOS Control Plane REST APIs:

- **Health & HTTP Hardening:** `/api/health`, `/actuator/health`, `/api/v3/api-docs`, `X-Correlation-ID`, security headers, content-type enforcement (`415`), and response-time SLA assertions.
- **Authentication, Cookies & Tenant Isolation (RBAC):** Signup, login, `HttpOnly; SameSite=Strict` refresh cookie rotation, token-reuse rejection, organization creation/switching, and cross-tenant `403 Forbidden` access denials.
- **HMAC-Signed Webhooks & Callbacks:** Exact `timestamp.nonce.rawBody` HMAC-SHA256 signing, replay protection (`401`), stale timestamp rejection (`401`), delivery deduplication, fingerprint grouping, and signed internal approval callback verification.
- **Domain CRUD & Governance Lifecycles:** Incidents, comments, state-machine validation, grounded AI analyses, versioned runbook creation/step editing/publish immutability, Java policy engine invariants, approvals, write-only encrypted integration credentials, postmortems, operations overview, dead letters, and hash-chained audit logs.
- **Contract Validation:** JSON Schema validation (`io.rest-assured:json-schema-validator`) derived from `packages/api-client/openapi.json`.

## Running Locally

Offline specification, HMAC signer, JSON Schema, and WireMock contract verification (no Docker required):

```powershell
Set-Location services/api-tests
.\gradlew.bat spotlessCheck test --no-daemon
```

Full live suite against a running Control Plane stack (for example `docker compose up -d`):

```powershell
Set-Location services/api-tests
.\gradlew.bat liveApiTest --no-daemon -Dapi.baseUrl=http://127.0.0.1:8080 -Dapi.hmacSecret=local-development-hmac-secret-change-before-production
```
