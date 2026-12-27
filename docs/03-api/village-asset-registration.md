# Village Asset Registration API

`POST /api/v1/providers/{providerId}/services/{serviceId}/assets`

Send an active provider owner's bearer token and `Content-Type: application/json`. The caller needs `asset.create` for the provider in the route. The service must belong to that provider and have active coverage for the target Village through an active assignment at every level. The Village and all geography ancestors must be active, and the pinned service revision must be approved.

```json
{
  "villageId": "36fb10e7-0aa1-4b81-993d-ec0158f88025",
  "externalAssetCode": "SENSOR-001",
  "name": "Water level sensor",
  "category": "SENSOR"
}
```

`externalAssetCode`, `name`, and `category` are trimmed. The code and category have 1–64 ASCII characters and start with a letter or digit. Both allow hyphens and underscores, and the external code also allows periods. The name has 1–160 characters and is intended for operational labels. Use the Village UUID and keep personal information out of asset names and codes.

`201 Created` returns `id`, `providerId`, `serviceId`, `villageId`, `externalAssetCode`, `name`, `category`, and `status` with value `ACTIVE`. The unique namespace spans all Villages for a provider and service, so moving the same request to a second Village cannot reuse its code.

| Status | Error code | Condition |
| --- | --- | --- |
| 400 | `INVALID_ASSET_INPUT` | Required UUID or asset field is invalid |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid authentication |
| 404 | `PROVIDER_NOT_FOUND` | Provider is missing, inactive, or outside the caller's owner grant |
| 404 | `SERVICE_NOT_FOUND` | Service is missing or belongs to a different provider |
| 409 | `ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED` | The requested Village has no valid active coverage for this service |
| 409 | `ASSET_CODE_CONFLICT` | This external code is already registered for the provider and service |

The asset and its `ASSET_REGISTERED` event commit together. See [OpenAPI](openapi.yaml) and the [handover](../07-handover/asset-registry.md).
