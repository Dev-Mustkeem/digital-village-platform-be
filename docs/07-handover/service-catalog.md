# Stage 3 Service Catalog Handover

Use an active provider and its owner account from the [Provider onboarding workflow](provider-management.md). The first Catalog slice supports one service revision through `DRAFT → SUBMITTED → APPROVED`.

1. As the provider owner, send `POST /api/v1/providers/{providerId}/services` with a bearer token and `Content-Type: application/json`:

   ```json
   {
     "code": "RURAL-SUPPORT",
     "name": "Rural Support",
     "description": "Assistance with local service requests."
   }
   ```

   Save the `id` and `revisionId` from `201 Created`. Codes are unique per provider after trimming and uppercasing.

2. As the same owner, send `POST /api/v1/providers/{providerId}/services/{serviceId}/submit`. **Request body: none.** The response status field changes to `SUBMITTED`.
3. As a global `super_admin`, send `POST /api/v1/providers/{providerId}/services/{serviceId}/approve`. **Request body: none.** The response status field changes to `APPROVED`.

The route's Provider ID must own the service. Wrong-provider create and submit requests return concealed 404s. Approving as a provider owner returns 403. An invalid workflow transition returns 409.

V11 creates `catalog_service`, `service_revision`, and `service_catalog_audit_event`. Catalog owns all three. Provider owns the active-state check. Identity owns the exact provider grant and global approver permission. Each successful mutation commits its own audit event with the revision state. Correlate audit records using the response `X-Correlation-ID`.

Verify with `./mvnw clean verify -Premote-integration`. See [ADR-0014](../01-architecture/adr/ADR-0014-service-catalog-first-revision.md), the [Catalog API contract](../03-api/service-catalog.md), and [OpenAPI](../03-api/openapi.yaml).

V11 applied to remote development PostgreSQL and the clean verification run passed all 32 tests. The Catalog test signed in two provider owners and a global approver. It verified duplicate codes within one provider, code reuse across providers, concealed cross-provider requests, denial of owner approval, invalid state transitions, and the three success audit events on one revision. Test records rolled back.

The [State assignment handover](state-service-assignment.md) uses an approved Catalog revision. Service activation, editing, rejection, a separate review queue, and additional revisions remain outside this slice.
