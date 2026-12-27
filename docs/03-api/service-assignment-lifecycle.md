# Service Assignment Lifecycle API

`PATCH /api/v1/providers/{providerId}/services/{serviceId}/assignments/{level}/{assignmentId}/status`

Send an eligible administrator bearer token and `Content-Type: application/json`. Use the assignment UUID returned by creation. The route's `level` is `state`, `district`, `taluka`, or `village`.

| Assignment level | Required grant for both status changes | Scope |
| --- | --- | --- |
| State | `super_admin` with `service.assign.state` | Global |
| District | `state_admin` with `service.assign.district` | District belongs to a State in the administrator's grants |
| Taluka | `district_admin` with `service.assign.taluka` | Taluka belongs to a District in the administrator's grants |
| Village | `taluka_admin` with `service.assign.village` | Village belongs to a Taluka in the administrator's grants |

## Preview and confirm

Send `GET` to the same URL with `?status=SUSPENDED` or `?status=ACTIVE`. The GET has no request body. The response lists the assignments that would change and supplies a quoted `ETag`. Copy that value, including its quotes, to the PATCH `If-Match` header. The PATCH JSON contains only `status` and `reason`. If no descendant will change, the header is optional.

The administrator at the selected level authorizes the cascade. The update includes only descendants of that assignment for the same service. Every affected assignment changes in one transaction.

## Suspend

```json
{
  "status": "SUSPENDED",
  "reason": "Scheduled maintenance"
}
```

The server suspends active descendants before the selected assignment, including active rows beneath a previously suspended intermediate assignment.

## Reactivate

```json
{
  "status": "ACTIVE",
  "reason": "Maintenance completed"
}
```

The server reactivates parent-first, including descendants independently suspended before the cascade. Ancestors outside the selected branch, the provider, and all affected geography must be active. The pinned service revision must be approved. If any affected descendant is ineligible, the transaction changes no statuses. A `200 OK` response includes the selected assignment and its latest `transitionVersion`, plus `updatedDescendantCount`. The selected assignment may already have the requested status while its descendants still need changes.

The audit reason is required and limited to 500 characters after trimming. Use operational context and keep secrets and personal data out of the reason.

| Status | Error code | Condition |
| --- | --- | --- |
| 400 | `INVALID_ASSIGNMENT_STATUS_INPUT` | Invalid UUID, level, status, or reason |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid authentication |
| 403 | `ACCESS_DENIED` | Caller lacks an eligible grant for the level |
| 404 | `ASSIGNMENT_NOT_FOUND` | Assignment is missing, outside scope, or unrelated to the route's provider or service |
| 409 | `ASSIGNMENT_STATUS_CONFLICT` | The entire selected branch already has the requested status |
| 409 | `ACTIVE_PARENT_ASSIGNMENT_REQUIRED` | A suspended ancestor prevents reactivation |
| 409 | `ASSIGNMENT_REACTIVATION_UNAVAILABLE` | Provider, geography, or pinned approval prerequisite failed |
| 412 | `ASSIGNMENT_CASCADE_PREVIEW_CHANGED` | The `If-Match` value does not match the current preview |
| 428 | `ASSIGNMENT_CASCADE_CONFIRMATION_REQUIRED` | The cascade will change descendants and `If-Match` is missing |

Each changed row receives a level-specific `*_SERVICE_ASSIGNMENT_SUSPENDED` or `*_SERVICE_ASSIGNMENT_REACTIVATED` audit event with the initiating administrator, geography target, parent assignment, prior and new status, reason, timestamp, correlation ID, and transition version. See [OpenAPI](openapi.yaml) and [handover](../07-handover/state-service-assignment.md#suspend-and-reactivate).
