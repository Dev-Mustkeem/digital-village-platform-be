# Stage 4 Asset Registry Handover

Activate a provider, approve its service, and assign it through State → District → Taluka → Village. Get the Village UUID from the assignment response. Sign in as the provider owner and send `POST /api/v1/providers/{providerId}/services/{serviceId}/assets` with the owner's bearer access token and `Content-Type: application/json`.

```json
{
  "villageId": "36fb10e7-0aa1-4b81-993d-ec0158f88025",
  "externalAssetCode": "SENSOR-001",
  "name": "Water level sensor",
  "category": "SENSOR"
}
```

Save the `id` from the `201 Created` response for internal asset references. Provider integrations can use the external code in the provider-service namespace. Matching is case-sensitive after trimming, and the same code across two Villages conflicts when the provider and service are the same.

- `404 PROVIDER_NOT_FOUND` or `404 SERVICE_NOT_FOUND` means the request does not resolve to a service in the owner's active provider scope.
- `409 ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED` means the requested service and Village lack valid active coverage. Check the geography, all assignments in the path, and the pinned approved revision.
- `409 ASSET_CODE_CONFLICT` means the code already exists for that provider and service.

Flyway V17 grants `asset.create` to service owners and creates the registry and audit tables. The registration transaction writes the asset and an `ASSET_REGISTERED` event containing the qualifying Village assignment, actor, and correlation ID.

`./mvnw -B -ntp clean verify -Premote-integration` applied V17 and passed all 37 tests against remote development PostgreSQL. Asset coverage includes denied cross-provider and cross-service requests, missing or suspended assignments, inactive geography, duplicate codes across Villages, case-sensitive codes, namespace reuse across services and providers, and audit attribution. Test records rolled back.

Provider-defined categories support this slice. Standard taxonomy, privacy decisions for person-linked records and metadata, relocation, and asset lifecycle remain open.

Use the [provider workspace](provider-workspace.md) to find assigned Villages and list or open previously registered assets.

See the [API contract](../03-api/village-asset-registration.md), [OpenAPI](../03-api/openapi.yaml), [asset data model](../02-domain/asset-registry-model.md), and [ADR-0016](../01-architecture/adr/ADR-0016-village-asset-registration.md).
