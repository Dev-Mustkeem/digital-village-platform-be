# Administrator Bootstrap and Login Handover

Build with Java 21 and `./mvnw package`. Flyway V4 adds the persistent bootstrap marker, provisioning audit events, and credential attempt counters. Use a dedicated operator DB identity and an audit reference from the deployment system.

```bash
java -jar target/digital-village-0.0.1-SNAPSHOT.jar identity-bootstrap <audit-reference> <approved-email>
java -jar target/digital-village-0.0.1-SNAPSHOT.jar identity-provision-satnavari <audit-reference>
```

Both commands run without HTTP and prompt for unique initial passwords on an attached terminal. Automated runners can supply one line per password through protected standard input. The Satnavari command reads the State, District, Taluka, and Village passwords in that order, resolves the approved contacts and active hierarchy in PostgreSQL, and creates the batch in one transaction. Failed runs create no partial batch. Bootstrap refuses a second completion. Store each resulting initial credential separately and share it only with its intended administrator through the approved channel.

| Login | Grant |
|---|---|
| `super.admin@gmail.com` | Global `super_admin` |
| `state.admin@gmail.com` | Maharashtra `state_admin` |
| `district.admin@gmail.com` | Nagpur District `district_admin` |
| `taluka.admin@gmail.com` | Nagpur Taluka `taluka_admin` |
| `vllage.admin@gmail.com` | Satnavari `village_admin` |

## Global-to-State delegation

Use a global `super_admin` bearer token and send `POST /api/v1/states/{stateId}/admins` with `Content-Type: application/json`:

```json
{
  "email": "new.state.admin@example.com",
  "role": "state_admin"
}
```

Use an existing active State UUID. A `201` response includes the assigned `stateId` and a temporary password that must be changed before login. A scoped administrator receives `403` even for their own State. V9 adds the permission and audit constraint. See the [State delegation contract](../03-api/state-admin-provisioning.md).

## State-to-District delegation

Use a State administrator's bearer token and send `POST /api/v1/districts/{districtId}/admins` with `Content-Type: application/json`:

```json
{
  "email": "new.district.admin@example.com",
  "role": "district_admin"
}
```

Use a District UUID inside an eligible State scope. The server creates the account, one scoped grant, and an audit event atomically. Copy the one-time `temporaryPassword` from the `201` response into the approved secret-sharing channel. The recipient changes it using `POST /api/v1/auth/initial-password` with `{"email":"new.district.admin@example.com","initialPassword":"<temporary password>","newPassword":"<chosen password>"}`. Retrying the create request returns `409` if the account already exists. No retry reveals the initial credential. See the [delegation contract](../03-api/district-admin-provisioning.md).

Configure the JWT verifier properties from the [Village handover](stage-2-village-read.md) plus `digital-village.jwt.private-key-file`, the path to a protected PKCS#8 DER RSA private key matching the configured public key. The signing key comes from the environment operator. Login returns `503` without it. Each administrator first calls `POST /api/v1/auth/initial-password`, then `POST /api/v1/auth/login`. See the [authentication contract](../03-api/authentication.md) and [OpenAPI](../03-api/openapi.yaml).

The current development workspace has a local-only 3072-bit RSA key at `.local/digital-village-jwt.der` and its matching settings in the ignored `src/main/resources/application.yml`. Directory and key permissions are `0700` and `0600`. Restart the development server after changing these settings. Keep the local signing key out of shared artifacts and issue separate keys for other environments.

Send login as `POST` with JSON credentials. If an older running build returns `401 AUTHENTICATION_REQUIRED` on this route, remove any inherited bearer header and restart with the current build. Current account credential endpoints ignore bearer headers. Protected geography requests still validate them.

Verify with `./mvnw verify -Premote-integration`. The integration test uses temporary signing material and synthetic credentials, rolls back its database fixtures, and presents the issued token to the Village endpoint. Key rotation, global admin recovery, and MFA remain pending. Agree on production edge limits and retention for credential attempt counters before rollout.

Flyway V5 adds refresh credential storage. Sign in to start an eight-hour session and receive an access and refresh pair. Use `POST /api/v1/auth/refresh` to replace the pair and `POST /api/v1/auth/logout` to revoke it. Send the latest refresh credential in JSON and serialize refresh attempts per session. Reuse revokes the whole session, and a lost response requires signing in again. Protect both tokens, keep them out of logs, and remove expired refresh history through a retention operation before long-running deployment. See [ADR-0010](../01-architecture/adr/ADR-0010-session-renewal-and-geography-discovery.md).

For logout in Postman, select **Body → raw → JSON** and send `{"refreshToken":"<latest refresh token>"}`. A successfully processed logout returns `204 No Content`. A missing or unsupported content type returns `415`, and an absent token field returns `400`.

## District-to-Taluka and Taluka-to-Village delegation

Use a District admin's bearer token for `POST /api/v1/talukas/{talukaId}/admins`:

```json
{
  "email": "new.taluka.admin@example.com",
  "role": "taluka_admin"
}
```

Use a Taluka admin's bearer token for `POST /api/v1/villages/{villageId}/admins`:

```json
{
  "email": "new.village.admin@example.com",
  "role": "village_admin"
}
```

Both requests use `Content-Type: application/json`. Each `201` response includes the assigned scope ID and a temporary password that must be changed before login. A wrong role returns `403` and an inactive or out-of-scope target returns a concealed `404`. V8 adds the permission mappings and audit constraints. See the [Taluka and Village contracts](../03-api/taluka-village-admin-provisioning.md).

## Remote development verification

Flyway applied V4 and all 15 tests passed. The non-HTTP commands provisioned the five accounts above. A separate read-only PostgreSQL query verified all five exact grants and audit events, that each account requires a password change, and that none has an issued session. The handover requires delivery of the initial secrets through the approved channel and configuration of the intended environment's JWT signing key.

The V5 rollout on remote development PostgreSQL passed 18 tests through `./mvnw clean verify -Premote-integration`. Tests verified normal rotation, reuse revocation without touching an independently issued session, idempotent logout, immediate access and refresh rejection after revocation, and scoped pagination across all four geography collections.

The V7 rollout passed 25 tests on remote development PostgreSQL. The delegation tests verified the forced-change credential, exact District grant, audit event, duplicate handling, and denied peer-role, higher-role, inactive and out-of-State requests. Test accounts and audit fixtures rolled back.

Flyway V8 applied on remote development PostgreSQL. The clean verification run passed 27 tests. The new tests verified the exact Taluka and Village grants, forced password changes, audit events, peer and higher-role denials, skipped-level denial, and concealed 404s for sibling branches and inactive ancestry. All test fixtures rolled back.

Flyway V9 applied on remote development PostgreSQL. The clean verification run passed 29 tests, including successful global-to-State provisioning, the exact State grant and audit record, concealed 404s for inactive or missing States, and 403 denials for State, District, Taluka, and Village admins attempting this operation. The test fixtures rolled back.
