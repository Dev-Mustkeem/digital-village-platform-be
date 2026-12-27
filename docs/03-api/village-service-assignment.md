# Village Service Assignment API

`POST /api/v1/providers/{providerId}/services/{serviceId}/village-assignments`

Send a Taluka admin's bearer access token and `Content-Type: application/json`. The account needs an explicit Taluka grant carrying `service.assign.village`. The Village and its Taluka, District, and State must be active. The provider must be active and own the service. The same service must have an active Taluka assignment in this Village's Taluka under active District and State assignments.

```json
{
  "villageId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

Use the target UUID from `GET /api/v1/villages`, which takes no request body. A `201 Created` response returns `id`, `serviceId`, `revisionId`, `talukaAssignmentId`, `talukaId`, `villageId`, and `status` with value `ACTIVE`. All IDs are UUIDs. The revision is inherited from the parent assignment chain.

| Status | Error code | Condition |
| --- | --- | --- |
| 400 | `INVALID_VILLAGE_ASSIGNMENT_INPUT` | A required UUID is missing or malformed |
| 401 | `AUTHENTICATION_REQUIRED` | Authentication is missing or invalid |
| 403 | `ACCESS_DENIED` | No eligible Taluka admin grant |
| 404 | `VILLAGE_NOT_FOUND` | Village is missing, has inactive geography, or is outside the caller's Taluka grants |
| 404 | `PROVIDER_NOT_FOUND`, `SERVICE_NOT_FOUND` | Provider is missing or inactive, or the service is missing from that provider |
| 409 | `ACTIVE_TALUKA_ASSIGNMENT_REQUIRED` | No matching active Taluka assignment under active District and State assignments |
| 409 | `VILLAGE_ASSIGNMENT_CONFLICT` | This Taluka assignment already has the requested Village |

The assignment and its `VILLAGE_SERVICE_ASSIGNED` event commit together. The event records the assignment UUID, actor UUID, correlation ID, and timestamp. Operational readiness also requires the configuration and assets specified by the blueprint. See [OpenAPI](openapi.yaml) and the [handover](../07-handover/state-service-assignment.md#village-assignment).
