# API Assign Service to State

`POST /api/v1/providers/{providerId}/services/{serviceId}/state-assignments` requires a global `super_admin` bearer token with `service.assign.state` and `Content-Type: application/json`.

```json
{
  "stateId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

Use an existing active State UUID. The service must belong to the active Provider identified in the path and its Catalog revision must be approved. The server chooses the approved revision UUID. An existing assignment for the same service and State returns a conflict.

`201 Created` returns `id`, `serviceId`, `revisionId`, `stateId`, and `status: ACTIVE`. The assignment and `STATE_SERVICE_ASSIGNED` event commit together. The event records the acting administrator, assignment, correlation ID, and time.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_STATE_ASSIGNMENT_INPUT` | Invalid Provider, service, or State UUID |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid bearer token |
| 403 | `ACCESS_DENIED` | Explicit global State-assignment grant required |
| 404 | `PROVIDER_NOT_FOUND`, `SERVICE_NOT_FOUND`, or `STATE_NOT_FOUND` | Missing or inactive Provider, mismatched or missing service, or missing State |
| 409 | `SERVICE_NOT_APPROVED`, `STATE_INACTIVE`, or `STATE_ASSIGNMENT_CONFLICT` | Service revision not approved, State inactive, or duplicate State assignment |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request requires JSON |

This endpoint establishes State availability. Lower geography levels and assignment lifecycle changes require separate contracts.
