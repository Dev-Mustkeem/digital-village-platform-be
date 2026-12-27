# ADR-0014 Service Catalog First Revision Workflow

- Status: Accepted for the Stage 3 Catalog slice
- Related requirements: FR-003 and FR-008

Catalog owns stable service identities, provider-local codes, revision content, and review audit events. A new service starts with revision 1 in `DRAFT`. A provider owner with a matching `service.create` or `service.submit` grant can create or submit within that active provider. A global `super_admin` with `service.approve` can approve a submitted revision while the provider remains active.

Provider owns its active-state check. Identity owns scope checks. The application coordinator locks the qualifying grant and active Provider row during each mutation. Catalog limits transitions to the selected Provider and service, and commits the associated revision audit event with the change.

This slice implements `DRAFT → SUBMITTED → APPROVED`. Approval applies to the submitted revision. It grants no geography assignment or service activation. Separate review routing, rejection, edits, additional revisions, and assignment require later contracts.

See the [Service Catalog API](../../03-api/service-catalog.md) for request bodies and error behavior.
