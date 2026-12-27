# Stage 3 Provider Management Handover

The first Stage 3 slice supports admin-led registration, verification by activation, and profile reads within provider scope. The Provider UUID is the API identifier. Duplicate registrations are prevented by the normalized issuing register and registration number pair. Operational contact name and email are required. An international phone is optional. The nominated owner login is separate from these contacts.

## Operator sequence

Use a global `super_admin` bearer token with `POST /api/v1/providers/onboarding` and `Content-Type: application/json`:

```json
{
  "legalName": "Example Rural Services Private Limited",
  "registrationAuthority": "IN-DEMO",
  "registrationNumber": "REG-2026-0042",
  "contactName": "Example Operations Contact",
  "contactEmail": "operations@example.com",
  "contactPhone": "+919876543210",
  "ownerEmail": "owner@example.com"
}
```

1. Save the UUID from the `201` response.
2. Verify the registration and nominated owner. Send `POST /api/v1/providers/{providerId}/activate` as a global admin. **Request body: none.**
3. Deliver the `temporaryPassword` from the activation response through the approved secret-sharing channel. Use a new owner email. If the email is already registered, activation returns `409` and the provider remains pending.
4. The owner calls `POST /api/v1/auth/initial-password` with `{"email":"owner@example.com","initialPassword":"<temporary password>","newPassword":"<chosen password>"}`, then logs in with `POST /api/v1/auth/login` and `{"email":"owner@example.com","password":"<chosen password>"}`.
5. Use the owner JWT with `GET /api/v1/providers/{providerId}`. **Request body: none.** The owner's provider returns `200`. Any other provider returns the same `404` as a missing provider.

## Database and audit

V10 adds the Provider-owned `provider` and `provider_audit_event` tables and the Identity-owned `provider_access_grant` table. No owner account or grant is created during onboarding. Activation commits the owner account, provider-scoped grant, active status, and audit records in the same PostgreSQL transaction. Provider events record actor, provider, owner ID when applicable, time, and request correlation ID. Audit records contain no temporary credentials.

| Table | Data and constraints |
|---|---|
| `provider` | UUID primary key, legal name, unique registration authority and number pair, operational contact, nominated owner email, pending or active status, and activation actor and timestamps |
| `provider_audit_event` | One onboarding and one activation event per provider. Each stores actor, correlation ID and time. Activation also records the new owner account ID |
| `provider_access_grant` | One initial `service_owner` grant per provider referencing the provider and new Identity account. The account is unique in this initial owner grant table |

Run `./mvnw clean verify -Premote-integration` to verify migration and scope behavior. See [ADR-0013](../01-architecture/adr/ADR-0013-provider-onboarding-and-ownership.md), the [API contract](../03-api/provider-management.md), and [OpenAPI](../03-api/openapi.yaml).

The clean verification run applied V10 to remote development PostgreSQL and passed 31 tests. Two newly activated owners signed in with their own accounts. Each could read their own provider, and cross-provider and missing-provider reads returned the same 404. The tests also verified duplicate registration handling, denied owner writes, and that an owner email conflict leaves the provider pending without a grant or activation event. Test fixtures rolled back.

The [Service Catalog handover](service-catalog.md) covers the first service revision workflow, and the [State assignment handover](state-service-assignment.md) covers its first assignment. Provider suspension, closure, and owner transfer remain pending.
