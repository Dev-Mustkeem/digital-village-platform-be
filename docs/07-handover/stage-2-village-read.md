# Stage 2 Village Read Handover

The first Stage 2 endpoint is `GET /api/v1/villages/{villageId}`. Identity & Access validates the current account, session, authorization version and geography read grants. Geography owns the ancestry query and checks that the Village, Taluka, District and State are active. An authenticated caller receives the same `VILLAGE_NOT_FOUND` response for absent, inactive or unauthorized records.

| Area | Reference |
|---|---|
| Scope policy | [Permission and scope matrix](../02-domain/identity-geography-permission-scope-matrix.md) |
| Bootstrap decision | [ADR-0008](../01-architecture/adr/ADR-0008-first-admin-bootstrap.md) |
| Read authorization and verification | [ADR-0009](../01-architecture/adr/ADR-0009-village-read-authorization.md) |
| Data and upgrade | [ERD](../02-domain/identity-geography-erd.md) and [Flyway conventions](../05-operations/database-migrations.md) |
| Token verification | [JWT authentication flow](../03-api/authentication.md) |
| Endpoint | [API contract](../03-api/geography-read-village.md) and [OpenAPI](../03-api/openapi.yaml) |

## Configuration and verification

The service uses `application.yml` for remote PostgreSQL. Flyway V2 adds the hierarchy, account, session, role and grant tables and seeds permission mappings. Integration fixtures use synthetic records inside transactions that roll back. Run `./mvnw clean verify -Premote-integration` against an approved remote development database. The integration test generates its own RSA key pair and signs genuine bearer tokens.

The first remote run applied V2. The final verification passed 13 tests (2 unit/architecture and 11 integration), with zero failures, errors or skips. Village cases exercised all scope levels, sibling isolation, permission and scope pairing, inactive ancestry, concealed 404s, and rejected tokens and sessions.

To configure the verifier, supply `digital-village.jwt.public-key` (Base64 DER-encoded X.509 RSA public key), `digital-village.jwt.key-id`, `digital-village.jwt.issuer`, and `digital-village.jwt.audience` as Spring properties. The service accepts one trusted key. Keep the signing private key with the authorized issuer. Use the environment configuration owner for database access and never share JARs containing the workspace credential file.

## Remaining Stage 2 work

V3 supports optional geography contacts. The [Satnavari seed runbook](../05-operations/seed-satnavari.md) records the development setup and rerun procedure.

The [administrator activation handover](administrator-activation.md) records bootstrap, password change, login, refresh rotation and logout. The [scoped list contract](../03-api/geography-lists.md) documents ID discovery without crossing scope boundaries. Admin recovery, privileged-account MFA, delegated administration and geography mutations remain pending.
