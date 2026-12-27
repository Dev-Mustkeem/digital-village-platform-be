# API Get Village

- Status: Implemented. Active in-scope reads and concealed 404s are approved.
- Requirements: FR-001, FR-008
- Method and path: `GET /api/v1/villages/{villageId}`
- Authentication: `Authorization: Bearer <access-token>`
- Permission: `geography.read` on an applicable grant
- Scope: Explicit global grant or a grant anchored to the Village, Taluka, District, or State in its stored path
- Idempotency: Safe, idempotent read with no request body
- Rate limit: Deployment limit to be confirmed

## Request and response

`villageId` is a UUID path parameter. A successful response is HTTP 200 with `Content-Type: application/json` and the following DTO:

```json
{
  "id": "36fb10e7-0aa1-4b81-993d-ec0158f88025",
  "code": "V014",
  "name": "Example Village"
}
```

Only the Village DTO is returned. Ancestor details, internal audit fields and administrative metadata are outside the contract. All responses include `X-Correlation-ID` and carry `Cache-Control: no-store`.

## Visibility

After authentication, verify `geography.read` and target containment using one grant. The Village, Taluka, District and State must all be active. Resolve scope and active filters before projecting the response. Every authenticated request that is missing permission, out of scope, inactive, or missing the resource receives the same status, error code and message.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_PATH_PARAMETER` | Authenticated request contains a malformed UUID |
| 401 | `AUTHENTICATION_REQUIRED` | Missing, invalid, expired, revoked, or stale access token. Include a Bearer challenge |
| 404 | `VILLAGE_NOT_FOUND` | Village is missing, inactive, outside scope, or the caller lacks the permission |

Use the [standard error envelope](api-conventions.md) with message `Village not found` for every concealed 404. The request path and correlation ID retain their usual definitions. Error details must reveal no existence or scope information.

## Acceptance evidence

- HTTP 200 for explicit global access and applicable State, District, Taluka and Village grants.
- Matching 404 code and message for missing, inactive, other-branch, and permission-denied targets. Test a Village beneath an inactive ancestor and a permission held only under an unrelated grant.
- HTTP 401 for absent, expired, revoked and stale tokens, including requests for unknown IDs. HTTP 400 for malformed UUIDs with a valid token.
- Assert exact DTO fields and response headers. Run integration cases against PostgreSQL.
