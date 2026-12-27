# API Assign Service to District

`POST /api/v1/providers/{providerId}/services/{serviceId}/district-assignments` requires a State admin bearer token and `Content-Type: application/json`.

```json
{
  "districtId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

The caller needs `service.assign.district` on an explicit State admin grant covering the target District. The server resolves the District's State from Geography. That State must have an active assignment for the **same service**. The District assignment inherits the exact approved revision from the State assignment. The owning Provider must still be active.

`201 Created` returns `id`, `serviceId`, `revisionId`, `stateAssignmentId`, `stateId`, `districtId`, and `status: ACTIVE`. The assignment and `DISTRICT_SERVICE_ASSIGNED` audit event commit together.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_DISTRICT_ASSIGNMENT_INPUT` | Invalid provider, service or District UUID |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid bearer token |
| 403 | `ACCESS_DENIED` | Caller lacks an eligible explicit State admin grant |
| 404 | `DISTRICT_NOT_FOUND` | District missing, inactive, or outside the caller's State. An inactive State is also concealed |
| 404 | `PROVIDER_NOT_FOUND` or `SERVICE_NOT_FOUND` | Provider missing or inactive, or service missing under that Provider |
| 409 | `ACTIVE_STATE_ASSIGNMENT_REQUIRED` | No active parent assignment for this service in the District's State |
| 409 | `DISTRICT_ASSIGNMENT_CONFLICT` | District already assigned under that State assignment |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request requires JSON |

District assignment creates no Taluka or Village availability.
