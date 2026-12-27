# ADR-0009 Village Read Authorization

- Status: Accepted for the Stage 2 read slice
- Related requirements: FR-001 and FR-008

## Decision

Require an authenticated session and a current `geography.read` grant that contains the requested Village. Enforce an active State, District, Taluka and Village in the lookup and return one concealed 404 outcome for authenticated missing, inactive, and unauthorized resources.

Validate access JWTs with Spring Security before reading current Identity & Access state. Limit token lifetime to five minutes. This slice uses one configured RS256 verification key and issuer/audience pair. The verifier remains closed to bearer authentication when the four JWT properties are absent. Identity & Access publishes the verified principal and effective read grants. Geography resolves ancestry and owns the filtered SQL projection.

## Alternatives and consequences

Permissions and scope encoded only in a JWT would remain stale after a change. Current account, session and grant checks preserve immediate enforcement at the cost of a PostgreSQL read per authenticated request. A distinct forbidden response for a known Village would disclose existence to out-of-scope callers. Matching concealment responses avoid that distinction.

## Rollout and revisit

Flyway V2 establishes the schema and five administrative role mappings. The [Village read contract](../../03-api/geography-read-village.md) and [OpenAPI definition](../../03-api/openapi.yaml) describe the released interface. Revisit single-key verification as part of the signing-key rotation and issuance work. Add separate decisions for delegated role changes or geography write operations.
