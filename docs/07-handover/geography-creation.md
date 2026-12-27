# Stage 2 Geography Creation Handover

A global `super_admin` can create State, District, Taluka, and Village records using the [creation APIs](../03-api/geography-create.md). Send a current access token and use the UUID returned by each creation as the parent path parameter in the next request. All created nodes are active. Scoped admins retain their read permissions and receive `403 ACCESS_DENIED` before parent lookup on writes.

V6 adds `geography.create`, case-insensitive code indexes, and the Geography-owned `geography_creation_audit` table. Each successful create commits its audit event with its node. Use the response `X-Correlation-ID` to match the event to the request.

| Area | Reference |
|---|---|
| Authority and persistence decision | [ADR-0011](../01-architecture/adr/ADR-0011-geography-creation.md) |
| Requests, responses and audit fields | [Create contract](../03-api/geography-create.md), [OpenAPI](../03-api/openapi.yaml), [ERD](../02-domain/identity-geography-erd.md) |
| Upgrade and verification | Run `./mvnw clean verify -Premote-integration` against approved development PostgreSQL. Restart the application after the build. |

Remote development PostgreSQL applied V6. The verification run passed 22 tests, including the four-level creation chain, parent links and audit records, case-insensitive duplicate handling, sibling code reuse, missing and inactive parents, and denied requests from every scoped admin level. The creation fixtures were rolled back.

The [administrator handover](administrator-activation.md) covers the implemented Global → State → District → Taluka → Village administrator delegation. Geography edits, deactivation, reparenting, contact assignment, and Village user management require separate decisions.
