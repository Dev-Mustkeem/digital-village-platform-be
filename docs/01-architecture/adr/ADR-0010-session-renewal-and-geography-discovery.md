# ADR-0010 Session Renewal and Geography Discovery

- Status: Accepted for Stage 2
- Related requirements: FR-001 and FR-008
- Decision owner: Digital Village technical owner

## Decisions

Use an eight-hour absolute administrator session and access JWTs valid for up to five minutes. Login returns a 256-bit opaque refresh credential. Store its SHA-256 digest only. Every successful refresh replaces the credential under a PostgreSQL session-row lock and retains the consumed digest until the session expires. Reuse revokes that entire session and emits an identity security event. Logout takes a refresh credential, is idempotent, and revokes the same session immediately. The API checks persisted revocation on every authenticated request.

Expose flat geography collections at each hierarchy level. The same scope and active-ancestry policy applies to detail and list queries. Filter rows before pagination, return `hasNext` from the next visible record, and expose no total counts or ancestor identifiers. Authenticated users with no applicable grant receive an empty page.

## Alternatives and consequences

Reusable refresh credentials provide weaker replay detection. Sliding sessions extend access indefinitely with continued use. The absolute deadline bounds that exposure and requires a new login at expiry. Clients serialize refresh requests per session and must sign in again after losing a rotation response.

Nested-only lists would require lower-level admins to know ancestor identifiers. Flat lists allow discovery within each assigned branch. Offset pagination is sufficient for the initial geography catalog and can shift when concurrent changes affect ordering.

## Rollout

Flyway V5 creates the refresh digest storage. Older access-only sessions expire on their original schedule. Sign in again to obtain a refresh credential. Use TLS, keep tokens out of logs, and implement refresh history cleanup after each owning session expires. The first deployment uses JSON token delivery for trusted clients. A future browser integration must define storage and CSRF behavior before exposing the auth flow broadly.
