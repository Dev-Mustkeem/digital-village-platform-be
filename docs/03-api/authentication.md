# Stage 2 JWT Authentication Flow

**Status:** First-admin bootstrap, credential activation, administrator login, refresh, logout, and scoped geography authentication are implemented. See the [session renewal ADR](../01-architecture/adr/ADR-0010-session-renewal-and-geography-discovery.md).

```mermaid
sequenceDiagram
    participant C as Client
    participant I as Identity and Access
    participant D as Identity store
    participant G as Geography
    C->>I: POST /api/v1/auth/login
    I->>D: Verify account and create session
    I-->>C: Access JWT and opaque refresh credential
    C->>I: GET /api/v1/villages/{villageId} with Bearer JWT
    I->>D: Check account, session, version and current grants
    I->>G: Invoke scoped village read with verified grants
    G-->>C: Village DTO or concealed 404
    C->>I: POST /api/v1/auth/refresh
    I->>D: Lock session and consume refresh credential
    I-->>C: New access and refresh pair
    C->>I: POST /api/v1/auth/logout
    I->>D: Revoke identified session
    I-->>C: 204 No Content
```

## Credentials and login

Require TLS for authentication and API traffic. Use Spring Security's supported password encoder and constant-cost verification for absent accounts, with generic failures for unknown account, invalid password or inactive account. Rate-limit login across account and client dimensions. The first-admin credential-change flow must complete before login can issue tokens. Do not log passwords, request bodies containing tokens, or Authorization headers.

Both operations accept JSON and use the standard [error envelope](api-conventions.md). See [OpenAPI](openapi.yaml) for field names.

Use method `POST`. Login, initial password change, refresh, and logout read credentials from their JSON bodies. They ignore inherited bearer headers, so an expired access token cannot block a new login. Protected geography routes still require a valid bearer token.

| Operation | Request fields | Success | Credential and policy errors |
|---|---|---|---|
| `POST /api/v1/auth/initial-password` | `email`, `initialPassword`, `newPassword` | `204`. Changes the credential once, advances authorization version, and revokes any existing sessions | `401 INVALID_CREDENTIALS`, `400 PASSWORD_POLICY_VIOLATION`, `429 TOO_MANY_ATTEMPTS` |
| `POST /api/v1/auth/login` | `email`, `password` | `200` with `accessToken`, `refreshToken`, `tokenType` and `expiresIn` | `401 INVALID_CREDENTIALS`, `403 PASSWORD_CHANGE_REQUIRED`, `429 TOO_MANY_ATTEMPTS`, `503 TOKEN_ISSUANCE_UNAVAILABLE` |

Emails are trimmed and lowercased. Choose a distinct initial replacement of 15–128 characters. Verification limits are 10 attempts per known account and 50 per direct source address in a five-minute PostgreSQL window, shared across both operations. Apply HTTPS and request-size limits at the edge. If deployed behind a shared proxy, validate the trusted client-address setup before public rollout.

## Access token and request checks

- Maximum lifetime is five minutes, with ten seconds of validation clock skew. Require issuer (`iss`), audience (`aud`), account ID (`sub`), session ID (`sid`), issued-at (`iat`), expiry (`exp`), and account authorization version (`av`).
- Spring Security verifies RS256 using one configured RSA public key of at least 2048 bits. Verify issuer, audience, key ID, required claims, and time bounds. With the JWT settings absent, bearer authentication fails closed while the health endpoints remain available.
- Keep private signing keys in deployment-managed secret storage. To rotate normally, publish the new verification key before signing with it and retain the old verification key through the maximum outstanding access token lifetime and skew. Define emergency key revocation separately.
- After JWT validation, load the current account and session. Require an active account, matching session ownership, an unexpired and unrevoked session, and a matching authorization version. Reject failures with 401. Fetch current grants from Identity & Access. Changes to effective permissions or scope must advance the affected authorization version transactionally.
- Geography evaluates `geography.read` and scope from the same grant and resolves the target's current ancestry. Permission denial for the first village detail route returns a concealed 404.

## Refresh and logout

Both operations use `{ "refreshToken": "<opaque-token>" }` over TLS. The refresh credential is the request credential, so omit the Authorization header. Login creates an eight-hour absolute session. Each rotation returns a new token pair after committing the old credential's consumption, with an access lifetime of at most five minutes and capped by the session deadline. Store and replace the new refresh credential securely. The API stores only SHA-256 digests.

Reuse of a consumed credential revokes the entire session and emits a security event before returning `401 INVALID_REFRESH_TOKEN`. Expired, unknown, and revoked credentials return the same error. Clients must serialize refresh calls for a session and sign in again if a response is lost. Login to other sessions remains unaffected.

`POST /api/v1/auth/logout` accepts the session's current or consumed refresh token and returns `204` when a nonblank token is supplied, even if it is unknown or already revoked. Use `Content-Type: application/json`. Missing or unsupported media types return `415 UNSUPPORTED_MEDIA_TYPE`. A missing or blank `refreshToken` returns `400 REFRESH_TOKEN_REQUIRED`. Successful revocation immediately invalidates outstanding access JWTs for that session. Clear tokens on the client to complete logout. Set edge request and rate limits before public rollout.

The verifier currently accepts one pinned public key and key ID. Multi-key rotation requires a separate rollout change before production. Before implementing the issuance and recovery operations, agree on token transport, issuer and audience values, key and rate-limit ownership, refresh/session lifetimes, and privileged-account MFA.

References: [JWT Best Current Practices](https://www.rfc-editor.org/rfc/rfc8725.html) and [OAuth 2.0 Security Best Current Practice, refresh token protection](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14).
