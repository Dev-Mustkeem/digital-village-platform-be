# Provider Workspace Handover

Use the active provider owner's bearer token for these Postman requests. All GETs on this page take **no request body**. The environment's `baseUrl` should include the API prefix and trailing slash, such as `http://localhost:8080/api/v1/`.

| Copy-paste Postman request | What it gives you |
| --- | --- |
| `GET {{baseUrl}}providers/{{providerId}}` | Provider profile |
| `GET {{baseUrl}}providers/{{providerId}}/services` | Services with their `id`, Catalog `code` and revision status |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}` | One service and its current Catalog revision |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/village-assignments` | Assigned Village names and UUIDs, assignment status and `activeCoverage` |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/assets` | Registered assets and their exact `externalAssetCode` values |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/assets/{{assetId}}` | One registered asset and its Village placement |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/api-keys` | Public key IDs, status, expiration, operation and last-used time |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/kpi-definitions` | Service KPI definitions and their currently effective versions |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/kpi-receipts` | Accepted ingestion receipts for the last 30 days, newest first |
| `GET {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/assets/{{assetId}}/kpi-readings/latest` | Latest accepted values per KPI for one asset |

List APIs return `items`, `limit`, `offset`, and `hasNext`. Use `?limit=20&offset=0` as the default page. The maximum page size is 100. Out-of-scope providers, services, and assets return concealed `404` responses.

## Set up an asset and send readings

1. List services and save the service's `id` as `serviceId` and `code` as `serviceCode`.
2. List assigned Villages and select a `villageId` with `activeCoverage: true`. List the assets already registered for the service and use the selected asset, or [register a new one](asset-registry.md).
3. Use the asset `id` as `assetId` for the dashboard and its exact `externalAssetCode` as `assetCode` in the reading body.
4. Check KPI definitions for the currently effective version. Issue an integration key if needed. [Key and ingestion request bodies](kpi-ingestion.md)
5. Send readings using the integration key. Use the owner token to list accepted receipts and open an asset's latest KPI dashboard.

Key statuses are `ACTIVE`, `EXPIRED`, and `REVOKED`. Use the public `id` from the key list to revoke a key. If the secret is lost, issue a replacement. The list returns no secrets or hashes.

`./mvnw -B -ntp clean verify -Premote-integration` applied V21 and passed all 39 tests against remote development PostgreSQL. The provider integration checks covered every inventory route, cross-provider concealment, asset isolation between services, pagination, key lifecycle status and secret omission, and service-scoped receipt history. Test records rolled back.

See [OpenAPI](../03-api/openapi.yaml) and [ADR-0020](../01-architecture/adr/ADR-0020-provider-inventory-reads.md).
