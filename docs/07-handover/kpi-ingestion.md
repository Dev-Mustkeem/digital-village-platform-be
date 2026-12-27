# Stage 5 KPI Ingestion Handover

Before ingesting, approve the Catalog service and its KPI versions, activate its Village service assignment, and register the asset there. Use the external asset code exactly as registered.

## Create an API key

`POST /api/v1/providers/{providerId}/services/{serviceId}/api-keys`

Use the active provider owner's bearer token and `Content-Type: application/json`.

```json
{
  "name": "station-primary",
  "expiresInDays": 30
}
```

Save the response's `id` for revocation and put the one-time `apiKey` value in an approved secret store. Validity defaults to 90 days and can be set from 1 to 90 days. The key works for the single provider and service in the route.

## Send an observation

`POST /api/v1/integrations/services/{serviceCode}/kpi-readings`

Use `Authorization: ApiKey <issued-api-key>` and `Content-Type: application/json`. Obtain the service code from the Catalog service response. Replace the example timestamp with the observation time inside the accepted window.

```json
{
  "schemaVersion": 1,
  "idempotencyKey": "station-2027-01-05T10:30:00Z",
  "recordedAt": "2027-01-05T10:30:00Z",
  "assetCode": "Station-001",
  "values": {
    "WATER_LEVEL": 84.5
  },
  "units": {
    "WATER_LEVEL": "cm"
  }
}
```

Send 1–100 scalar values in a JSON body of at most 64 KiB. Include every KPI marked required in the schema effective at `recordedAt`. Omit unavailable optional values. `units` is optional. A numeric value without a unit assertion uses its version's unit. If a unit is supplied, it must match the version exactly. KPI codes are normalized using the definition's code rules. Use UTC timestamps within the last seven days or up to five minutes ahead, with microsecond precision or coarser.

`202 Accepted` returns `id`, `assetId`, `recordedAt`, `ingestedAt`, `readingCount`, and the original accepted `correlationId`. Store the receipt ID. A retry with the same normalized observation and idempotency key returns the original receipt and `Idempotency-Replayed: true`. A changed observation with an already accepted key returns `409 IDEMPOTENCY_CONFLICT`. Rejected requests do not reserve the key. API header `X-Correlation-ID` traces the current request, and the receipt's correlation ID traces the original acceptance.

## Read a receipt

`GET /api/v1/integrations/services/{serviceCode}/kpi-receipts/{receiptId}` takes no body. Use a live API key for the same provider and service. A receipt also remains accessible with a replacement key after rotation.

The [provider workspace](provider-workspace.md) also lists recent receipts and key statuses with the owner's bearer token.

## Read latest KPI values for an asset

```text
GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/assets/{{assetId}}/kpi-readings/latest
```

Use the provider owner's bearer token. This GET takes no request body. Set `assetId` to the `id` from the asset registration response or the `assetId` from a KPI receipt.

`200 OK` returns one latest reading per KPI code, with the accepted value, unit, `recordedAt`, `ingestedAt`, and definition version UUID and number. The window covers the last 30 days and up to five minutes of allowed clock skew ahead. An active asset with no readings in that window returns `items: []`. A look-up across providers or services returns a concealed `404`.

Selection uses observation time before ingestion time, so an older reading uploaded later cannot replace the newer observation. A suspended Village assignment stops new readings while the provider owner can still see previously accepted values. See [ADR-0019](../01-architecture/adr/ADR-0019-provider-kpi-dashboard.md).

`./mvnw -B -ntp clean verify -Premote-integration` applied V20 and passed all 39 tests against remote development PostgreSQL. The dashboard checks covered owner access, cross-provider and cross-service concealment, rejected API-key authentication, late arrivals, original units and schema versions, and empty results for an asset with no readings.

## Rotate or revoke a key

Issue a replacement with the first endpoint, deploy it to the integration, verify a receipt or retry with the replacement, and then revoke the previous key. For suspected exposure, revoke immediately and review ingestion receipts and audit records. Keep credentials out of URLs, logs and handover files.

`POST /api/v1/providers/{providerId}/services/{serviceId}/api-keys/{keyId}/revoke`

Use the active owner's bearer token.

```json
{
  "reason": "Rotation complete"
}
```

`204 No Content` confirms revocation. Subsequent uses of that key return `401 INVALID_INTEGRATION_KEY`. V19 stores the credential hash and public identifier, expiry, last-used timestamp, and audit events.

## Diagnose a rejection

| Response | What to check |
| --- | --- |
| `400 INVALID_KPI_ENVELOPE` or `TIMESTAMP_OUTSIDE_WINDOW` | Verify the JSON envelope, unique field names, schema version, timestamp and identifiers |
| `401 INVALID_INTEGRATION_KEY` | Verify key expiry, revocation status and service code. Use the `ApiKey` scheme |
| `404 ASSET_NOT_FOUND` or `RECEIPT_NOT_FOUND` | Check the asset code or receipt UUID in the credential's provider-service scope |
| `409 ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED` | Confirm active Village coverage and the approved pinned revision |
| `409 IDEMPOTENCY_CONFLICT` | Retry the original observation or use a new key for a different observation |
| `413 KPI_BODY_TOO_LARGE` | Reduce the JSON request to 64 KiB or less |
| `422` | Compare required fields, value types and bounds, effective codes and units at observation time |
| `429 KPI_RATE_LIMITED` | Back off using `Retry-After`. All keys and receipt lookups share 120 requests per UTC minute for the service |

V19 commits the receipt, one reading per supplied value, and one `KPI_READINGS_ACCEPTED` outbox row together. V20 indexes receipts for the provider dashboard. Outbox publication, batch APIs, and time-window aggregates remain open. See [OpenAPI](../03-api/openapi.yaml), the [data model](../02-domain/kpi-ingestion-model.md), and [ADR-0018](../01-architecture/adr/ADR-0018-kpi-ingestion.md).

`./mvnw -B -ntp clean verify -Premote-integration` applied V19 and passed all 39 tests against remote development PostgreSQL. The ingestion integration test verified provider and service isolation, age and size bounds, effective-version selection, invalid values and units, idempotent replay and conflict, receipt scope, active assignment requirements, rotation and revocation, rate limiting, and a single committed reading and outbox row. Test records rolled back.
