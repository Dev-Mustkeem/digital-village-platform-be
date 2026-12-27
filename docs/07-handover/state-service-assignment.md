# Stage 3 Service Assignment Handover

Start with an active Provider and an approved service revision. See the [Catalog workflow](service-catalog.md).

Use a global `super_admin` bearer token and send `POST /api/v1/providers/{providerId}/services/{serviceId}/state-assignments` with `Content-Type: application/json`:

```json
{
  "stateId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

Use the actual active State UUID from `GET /api/v1/states`, which has no request body. The assignment response is `201 Created` with an assignment ID, service ID, exact approved revision ID, State ID and status `ACTIVE`.

V12 grants `service.assign.state` to `super_admin`. The Service Assignment module owns `state_service_assignment` and `state_service_assignment_event`. A unique service-and-State pair prevents duplicates. A composite foreign key prevents binding an assignment to another service's revision. The event records the actor and request correlation ID in the same transaction as the assignment.

Unapproved services return `409 SERVICE_NOT_APPROVED`. Provider owners and scoped geography admins receive `403 ACCESS_DENIED`. An inactive State returns `409 STATE_INACTIVE`. Retrying an existing assignment returns `409 STATE_ASSIGNMENT_CONFLICT`.

Verify through `./mvnw clean verify -Premote-integration`. See [ADR-0015](../01-architecture/adr/ADR-0015-state-service-assignment.md), the [API contract](../03-api/state-service-assignment.md), and [OpenAPI](../03-api/openapi.yaml).

V12 applied to remote development PostgreSQL and all 33 tests passed. The assignment test verified both draft and submitted revision rejection, missing and inactive States, owner and scoped-admin denials, anonymous access rejection, exact approved revision binding, duplicate prevention, and a single success audit event. Its records rolled back.

## District assignment

Sign in as a State admin. Use a District in the caller's State from `GET /api/v1/districts`, which has no request body. Send `POST /api/v1/providers/{providerId}/services/{serviceId}/district-assignments` with the State admin bearer token and `Content-Type: application/json`:

```json
{
  "districtId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

The District needs an active State assignment for the same service in its own State. The `201` response returns `stateAssignmentId` and inherits that assignment's `revisionId`. Missing or suspended parent assignments return `409 ACTIVE_STATE_ASSIGNMENT_REQUIRED`. A District outside the caller's eligible State grants returns a concealed `404`.

V13 adds the State admin permission and the District assignment and audit tables. Foreign keys ensure that the District and parent assignment share the same State. The creation workflow locks the active State assignment until the District assignment and audit event commit. See the [District assignment API](../03-api/district-service-assignment.md).

On remote development PostgreSQL, V13 was present and all 34 tests passed. The District test verified that an assignment in another State cannot satisfy the parent requirement, a suspended parent is rejected, a District outside the actor's State is concealed, and a valid child inherits its exact parent assignment and revision. Test records rolled back.

## Taluka assignment

Sign in as the District admin for the target Taluka. Get its UUID from `GET /api/v1/talukas`, which takes no request body. Send `POST /api/v1/providers/{providerId}/services/{serviceId}/taluka-assignments` with the District admin bearer token and `Content-Type: application/json`.

```json
{
  "talukaId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

First assign the service to that District under an active State assignment. A successful `201` response includes `districtAssignmentId` and the inherited `revisionId`. An out-of-scope or inactive Taluka returns `404 TALUKA_NOT_FOUND`. A missing or suspended required parent returns `409 ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED`. Retrying an existing assignment returns `409 TALUKA_ASSIGNMENT_CONFLICT`.

Flyway V14 grants `service.assign.taluka` to District admins and creates the Taluka assignment and audit tables. Composite foreign keys keep the assignment and the target Taluka under the same District. The ancestry locks remain held until the assignment and `TALUKA_SERVICE_ASSIGNED` event commit.

`./mvnw clean verify -Premote-integration` applied V14 on remote development PostgreSQL and passed all 35 tests. The Taluka test covered sibling District concealment, a missing or suspended District assignment, a suspended State assignment, unauthorized roles, revision inheritance, duplicate prevention, and a single audit event. Test records rolled back.

See the [Taluka assignment API](../03-api/taluka-service-assignment.md) and [OpenAPI](../03-api/openapi.yaml).

## Village assignment

Sign in as a Taluka admin for the target Village. Get its UUID from `GET /api/v1/villages`, which takes no request body. Send `POST /api/v1/providers/{providerId}/services/{serviceId}/village-assignments` with the Taluka admin bearer token and `Content-Type: application/json`.

```json
{
  "villageId": "36fb10e7-0aa1-4b81-993d-ec0158f88025"
}
```

First assign the service to that Taluka under active District and State assignments. The `201` response includes `talukaAssignmentId` and the inherited `revisionId`. A missing or suspended assignment in that chain returns `409 ACTIVE_TALUKA_ASSIGNMENT_REQUIRED`. An inactive or out-of-scope Village returns a concealed `404 VILLAGE_NOT_FOUND`. A repeated assignment returns `409 VILLAGE_ASSIGNMENT_CONFLICT`.

Flyway V15 grants `service.assign.village` to Taluka admins and adds the Village assignment and audit tables. Composite foreign keys require the Village and parent assignment to share the same Taluka. The transaction holds shared locks on the validated assignment ancestry and commits the new assignment with its `VILLAGE_SERVICE_ASSIGNED` event.

`./mvnw clean verify -Premote-integration` applied V15 on remote development PostgreSQL and passed all 36 tests. The Village test verified sibling-Taluka concealment, denial for a missing or suspended parent, denial when a District or State ancestor was suspended, role denials, exact revision inheritance, duplicate prevention, and one audit event. Test records rolled back.

See the [Village assignment API](../03-api/village-service-assignment.md) and [OpenAPI](../03-api/openapi.yaml).

## Suspend and reactivate

Send `PATCH /api/v1/providers/{providerId}/services/{serviceId}/assignments/{level}/{assignmentId}/status` with the same administrator role and scope required to create that assignment. Use `state`, `district`, `taluka`, or `village` for `level` and use the assignment UUID from the creation response. Include the bearer token and `Content-Type: application/json`.

First send a bodyless `GET` to the same URL with `?status=SUSPENDED` or `?status=ACTIVE`. Copy the response's quoted `ETag` verbatim into the PATCH `If-Match` header. The header is optional for a change with no affected descendants. The administrator for the selected assignment authorizes the whole branch. The server suspends descendants first and reactivates parents first in a single transaction.

```json
{
  "status": "SUSPENDED",
  "reason": "Scheduled maintenance"
}
```

Reactivation covers all suspended descendants, including assignments suspended before the higher-level action. An inactive external ancestor, inactive affected geography or provider, or unapproved revision blocks the whole operation.

```json
{
  "status": "ACTIVE",
  "reason": "Maintenance completed"
}
```

A `200` response includes the selected assignment UUID, pinned revision, status, per-assignment `transitionVersion`, and `updatedDescendantCount`. Fetch a preview if a PATCH returns `428 ASSIGNMENT_CASCADE_CONFIRMATION_REQUIRED`. Refresh the preview after `412 ASSIGNMENT_CASCADE_PREVIEW_CHANGED`. The cascade uses the existing V16 schema. It rechecks the preview while holding the State assignment root lock and writes a versioned event for each changed row. The events share the initiating administrator, reason, and correlation ID.

`./mvnw clean verify -Premote-integration` passed all 36 tests against remote development PostgreSQL. Coverage included missing and stale `If-Match` values, a changed branch after preview, header-free Village changes, sibling branch isolation, cascade suspension and reactivation, inactive Village rejection, and audit attribution to the initiating administrator. Test records rolled back.

See the [lifecycle API](../03-api/service-assignment-lifecycle.md) for the permission matrix and error codes, [OpenAPI](../03-api/openapi.yaml) for both request examples, and [ADR-0015](../01-architecture/adr/ADR-0015-state-service-assignment.md) for the policy.
