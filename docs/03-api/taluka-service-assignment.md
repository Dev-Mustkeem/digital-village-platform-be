# Taluka Service Assignment API

`POST /api/v1/providers/{providerId}/services/{serviceId}/taluka-assignments`

Send a District admin's bearer access token and `Content-Type: application/json`. The account needs an explicit District grant carrying `service.assign.taluka`. The provider must be active and own the service. The Taluka, its District, and its State must all be active. The same service must have an active assignment in the Taluka's District under an active State assignment.

```json
{
  "talukaId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

Use the target UUID from `GET /api/v1/talukas`, which takes no request body. A `201 Created` response returns `id`, `serviceId`, `revisionId`, `districtAssignmentId`, `districtId`, `talukaId`, and `status` with value `ACTIVE`. All IDs are UUIDs. The revision is inherited from the District assignment's State parent.

| Status | Error code | Condition |
| --- | --- | --- |
| 400 | `INVALID_TALUKA_ASSIGNMENT_INPUT` | A required UUID is missing or malformed |
| 401 | `AUTHENTICATION_REQUIRED` | Authentication is missing or invalid |
| 403 | `ACCESS_DENIED` | No eligible District admin grant |
| 404 | `TALUKA_NOT_FOUND` | Taluka is missing, has inactive geography, or is outside the caller's District grants |
| 404 | `PROVIDER_NOT_FOUND`, `SERVICE_NOT_FOUND` | Provider is missing or inactive, or the service is missing from that provider |
| 409 | `ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED` | No matching active District assignment under an active State assignment |
| 409 | `TALUKA_ASSIGNMENT_CONFLICT` | This District assignment already has the requested Taluka |

The assignment and its `TALUKA_SERVICE_ASSIGNED` event commit together. The event records the assignment UUID, actor UUID, correlation ID, and timestamp. See [OpenAPI](openapi.yaml) and the [handover](../07-handover/state-service-assignment.md#taluka-assignment).
