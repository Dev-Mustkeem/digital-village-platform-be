# API Scoped Geography Lists

Use `GET /api/v1/states`, `GET /api/v1/districts`, `GET /api/v1/talukas`, and `GET /api/v1/villages` with a bearer access JWT.

Each record requires a `geography.read` grant on the same node or a matching ancestor. All nodes in its hierarchy path must be active. A village grant can list its village. The States, Districts and Talukas collections return empty pages for that grant. A district grant covers the district and eligible descendants, including only villages under that district.

The API filters visibility in PostgreSQL before applying `limit` and `offset`. The default limit is 20 and the maximum is 100. The default offset is zero. Pages are ordered by code and then UUID. The response contains only geography IDs, codes and names. Check `hasNext` to determine whether another visible page exists.

```json
{
  "items": [
    {"id": "36fb10e7-0aa1-4b81-993d-ec0158f88025", "code": "SATNAVARI", "name": "Satnavari"}
  ],
  "limit": 20,
  "offset": 0,
  "hasNext": false
}
```

| HTTP | Condition |
|---|---|
| 200 | Valid request. Includes empty pages when no applicable grant or matching row exists |
| 400 | Invalid pagination, `INVALID_PAGINATION` |
| 401 | Missing or invalid bearer credentials, revoked session, or stale authorization version |

Responses include `X-Correlation-ID` and disable caching. See the [OpenAPI contract](openapi.yaml) and [Village detail contract](geography-read-village.md).
