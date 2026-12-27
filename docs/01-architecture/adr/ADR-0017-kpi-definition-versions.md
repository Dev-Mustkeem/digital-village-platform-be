# ADR-0017 KPI Definition Versions

- Status — Accepted for Stage 4
- Related requirements — FR-005 and the blueprint's KPI schema and revision rules

The KPI module owns a stable, service-local code and immutable schema snapshots. A provider owner creates drafts and submits them with `kpi.definition.write`. A global super admin with `kpi.definition.approve` approves submitted versions after Catalog approval of the service. Both roles can review definitions with `kpi.definition.read`. KPI scope is the service as a whole, so schema management does not require Village assignment.

Creating a definition also creates version 1 in the same transaction. Subsequent versions carry complete configuration and receive increasing numbers under a definition row lock. The database permits only `DRAFT → SUBMITTED → APPROVED` status changes and rejects schema updates. A mistaken draft can be superseded by a new draft. Approval numbers and effective start times must advance together. Immediate approvals use the database clock, and scheduled approvals take effect by time comparison. Previous approvals remain available for historical interpretation. Each successful step is audited with the actor, version, timestamp, and request correlation ID.

V18 stores schema content as typed JSONB snapshots. Schema validation is constrained to known value types, compatible bounds, and explicit aggregation policies. Ratio approvals require two distinct effective numeric inputs from the same service. Unit symbols are provider-supplied labels and `1` is dimensionless. Aggregation processing, compatible historical units, late data, and zero-denominator behavior belong to the ingestion and reporting contracts. See the [KPI data model](../../02-domain/kpi-definition-model.md) and [handover](../../07-handover/kpi-definitions.md).
