# Stage 4 KPI Definitions and Versioning Handover

Base path `/api/v1/providers/{providerId}/services/{serviceId}/kpi-definitions`. The active provider owner creates and submits drafts. A global `super_admin` approves versions after the Catalog service is approved. Both can list definitions and review history. Use bearer authentication and `Content-Type: application/json` for requests with a JSON body.

## Create the definition

`POST` the base path.

```json
{
  "code": "WATER_LEVEL",
  "schema": {
    "name": "Water level",
    "valueType": "DECIMAL",
    "unit": "cm",
    "required": true,
    "sensitivity": "INTERNAL",
    "validation": {"minimum": 0, "maximum": 200},
    "aggregation": {"method": "AVG", "weighting": "SAMPLE_COUNT", "nullHandling": "SKIP"}
  }
}
```

Save `definitionId` and the version number from the `201 Created` response. The response `id` is the immutable version UUID. Codes are trimmed and uppercased, start with a letter, and use letters, digits, and underscores up to 64 characters.

## Create a later version

`POST {base}/{definitionId}/versions` with the entire new schema.

```json
{
  "name": "Water level",
  "valueType": "DECIMAL",
  "unit": "m",
  "required": true,
  "sensitivity": "INTERNAL",
  "validation": {"minimum": 0, "maximum": 2},
  "aggregation": {"method": "AVG", "weighting": "SAMPLE_COUNT", "nullHandling": "SKIP"}
}
```

## Submit and approve

`POST {base}/{definitionId}/versions/{version}/submit` takes no request body.

`POST {base}/{definitionId}/versions/{version}/approve` takes `{}` for immediate approval. For scheduled approval, use a future instant. The scheduled version leaves the current version effective until its start.

```json
{
  "effectiveFrom": "2099-01-01T00:00:00Z"
}
```

Both actions return `200 OK`. `GET {base}` lists definitions with `effectiveVersion` at query time. `GET {base}/{definitionId}/versions` lists the complete history in descending version order. Both GETs take no request body and accept optional `limit` and `offset` query parameters.

## Schema compatibility

| Setting | Accepted values and rules |
| --- | --- |
| `valueType` | `INTEGER`, `DECIMAL`, `BOOLEAN`, `TEXT` |
| `unit` | Required for numeric types, omitted for boolean and text. Use `1` for dimensionless numeric values |
| `validation` | Optional. Numeric types use inclusive `minimum` and `maximum`. Text uses inclusive `minLength` and `maxLength` from 0 to 4096 Unicode code points. Boolean takes no bounds |
| Numeric bounds | Signed 64-bit values for `INTEGER`. Decimal bounds support up to 38 significant digits, 38 whole-number positions and 18 decimal places |
| `aggregation.method` | `SUM`, `AVG`, `MIN`, and `MAX` require numeric values. `COUNT`, `DISTINCT_COUNT`, and `NONE` accept all types. `RATIO` requires `DECIMAL` and distinct `numeratorCode` and `denominatorCode` with effective numeric non-ratio versions in the same service at approval |
| `weighting` | `SAMPLE_COUNT` for `AVG`, based on sums and sample counts. `NONE` for other methods |
| `nullHandling` | `SKIP` for all methods. `ZERO` is also allowed for `SUM`, `AVG`, `MIN`, and `MAX` |
| `sensitivity` | `PUBLIC`, `INTERNAL`, or `RESTRICTED` |

`409 KPI_EFFECTIVE_FROM_CONFLICT` means the requested effective time is in the past, or the version number or start time does not follow the latest approval. `409 KPI_VERSION_STATE_CONFLICT` means the version is already submitted or approved, or has not been submitted for approval. `409 KPI_RATIO_INPUTS_REQUIRED` means at least one ratio input lacks an eligible version at the requested start. Unknown or out-of-service definitions return a concealed `404`.

V18 creates the definition, version and workflow audit tables. The `KPI_VERSION_DRAFTED`, `KPI_VERSION_SUBMITTED`, and `KPI_VERSION_APPROVED` events record every successful workflow change. The [Stage 5 ingestion handover](kpi-ingestion.md) explains how readings use effective versions. Aggregation execution, publication access, and revision rejection remain open.

`./mvnw -B -ntp clean verify -Premote-integration` passed all 38 tests against remote development PostgreSQL after V18 applied. The KPI integration test verified scope and approval denials, duplicate codes, invalid and misspelled validation rules, draft and scheduled versions leaving the effective version unchanged, preserved historical units and bounds, ratio input eligibility, and audit attribution. Test records rolled back.

See [OpenAPI](../03-api/openapi.yaml), the [data model](../02-domain/kpi-definition-model.md), and [ADR-0017](../01-architecture/adr/ADR-0017-kpi-definition-versions.md).
