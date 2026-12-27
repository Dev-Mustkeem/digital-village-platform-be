# API Geography Creation

Each operation requires a valid bearer access JWT and `geography.create` from an explicit global `super_admin` grant. The Geography module resolves the parent from the path. New nodes are active.

| Operation | Parent requirement |
|---|---|
| `POST /api/v1/states` | No parent |
| `POST /api/v1/states/{stateId}/districts` | Existing active State |
| `POST /api/v1/districts/{districtId}/talukas` | Existing active District and State |
| `POST /api/v1/talukas/{talukaId}/villages` | Existing active Taluka, District and State |

Send `Content-Type: application/json` and a body such as `{"code":"NAGPUR","name":"Nagpur"}`. Both fields are required. The server trims both and uppercases the code. Codes have 1–32 ASCII characters, begin with a letter or digit, and may contain letters, digits, hyphens, or underscores. Names have 1–150 characters after trimming and contain no control characters. Parent IDs are UUIDs. Contacts are managed separately from this contract.

Success is `201 Created` with `id`, `code`, and `name`. Village creation also returns a `Location` header for the existing Village detail route. Retries with an already-used code return a conflict. An existing code may be used under a different parent at the same level.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_GEOGRAPHY_INPUT` | Missing or invalid name or code |
| 400 | `INVALID_PATH_PARAMETER` | Malformed parent UUID |
| 400 | `MALFORMED_REQUEST` | Malformed or absent JSON body |
| 401 | `AUTHENTICATION_REQUIRED` | Missing, invalid or revoked bearer token |
| 403 | `ACCESS_DENIED` | Caller lacks the required global create grant. Evaluated before parent lookup |
| 404 | `GEOGRAPHY_PARENT_NOT_FOUND` | Parent ID does not exist at the required hierarchy level |
| 409 | `GEOGRAPHY_PARENT_INACTIVE` | Parent or an ancestor is inactive |
| 409 | `GEOGRAPHY_CODE_CONFLICT` | Code already exists in that level and parent scope |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Missing or unsupported request Content-Type |

## Audit event

Each successful creation stores `GEOGRAPHY_CREATED` with outcome `SUCCESS`, the actor's account UUID, target level and UUID, parent UUID when applicable, event time, and `X-Correlation-ID`. The audit record excludes credentials, contact details, and raw request content. The node and event commit together. Requests that fail authorization or validation create neither a node nor a success event.
