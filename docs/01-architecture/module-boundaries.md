# Module Boundaries

## Rules

- A domain module may depend on Java, framework APIs, and `com.digitalvillage.shared` technical primitives.
- A domain module must not import another domain module's internal types.
- Repositories, entities, and database tables belong to exactly one module.
- Cross-module reads require an explicit query contract; cross-module writes call the owning module.
- Circular dependencies and shared mutable entity graphs are prohibited.

Geography consumes the published `identityaccess.application.GeographyReadPrincipal` contract for authenticated reads. Identity & Access loads current sessions and grants. Geography owns the ancestry and active-state query. The architecture test allows this dependency explicitly.
- `shared` contains no business rules, business entities, or module-specific vocabulary.

## Reserved modules

| Package | Responsibility |
|---|---|
| `identityaccess` | Identity and access-control capabilities |
| `geography` | Administrative geography hierarchy |
| `provider` | Provider profile and lifecycle |
| `servicecatalog` | Service definitions, revisions, and approval |
| `serviceassignment` | Hierarchical service availability assignments |
| `asset` | Service assets and village placement |
| `kpi` | KPI definitions, ingestion, readings, and aggregation metadata |
| `citizen` | Citizen profile and citizen-facing access policy |
| `appointment` | Appointment availability and lifecycle |
| `grievance` | Grievance intake and lifecycle |
| `sla` | SLA policy and clocks |
| `notification` | Notification preferences and delivery |
| `reporting` | Non-authoritative read models and reporting queries |
| `audit` | Append-only business and security audit records |

These descriptions establish ownership only. They do not approve entities, tables, APIs, or business behavior.

Provider owns registration, profile persistence, lifecycle transitions, and business audit. Identity & Access owns the owner account and Provider scope grant. The onboarding and activation coordinator calls both modules and owns their transaction boundary. See [ADR-0013](adr/ADR-0013-provider-onboarding-and-ownership.md).

Service Catalog owns service identities, revision workflow, and Catalog events. Its coordinator uses Provider's active-state contract and Identity's exact owner or global approver grant. See [ADR-0014](adr/ADR-0014-service-catalog-first-revision.md).

Service Assignment owns State, District, Taluka and Village assignments and their audit records. The State coordinator verifies global permission, Provider activity, Catalog approval and State activity. The District, Taluka and Village coordinators verify the corresponding parent geography grant and active geography ancestry, then bind the same service's active parent assignment and inherit its approved revision. The lifecycle coordinator authorizes the selected assignment with the existing level-specific grant, applies confirmed changes to its branch, and checks Provider, Catalog, Geography and assignment ancestry for reactivation. See [ADR-0015](adr/ADR-0015-state-service-assignment.md).

Asset owns registry records, their primary Village placement, and registration audit events. The registration coordinator obtains the owner grant from Identity, ownership and approval from Catalog, active Village geography and Service Assignment coverage, and commits the Asset write in one transaction. See [ADR-0016](adr/ADR-0016-village-asset-registration.md).

KPI owns service-local definition identities, immutable version content, effective times and workflow audit. The KPI coordinator obtains the provider owner or global approver grant from Identity and verifies service ownership and approval through Catalog. See [ADR-0017](adr/ADR-0017-kpi-definition-versions.md).

Identity owns integration credentials and their lifecycle audit. KPI owns observation validation, ingestion receipts, rate counters, readings and the ingestion outbox. The ingestion coordinator resolves live credential, Asset Registry and assignment scope before writing through KPI. See [ADR-0018](adr/ADR-0018-kpi-ingestion.md).

The provider dashboard coordinator checks the live owner grant, service ownership and active asset scope before querying accepted readings through KPI. See [ADR-0019](adr/ADR-0019-provider-kpi-dashboard.md).

The provider inventory coordinator scopes Catalog, Asset, Identity, Service Assignment, Geography, and KPI reads to the active provider owner and selected service. Each module supplies its own metadata. See [ADR-0020](adr/ADR-0020-provider-inventory-reads.md).

Identity owns citizen credentials and sessions. Citizen owns profile preferences, publication settings, and the public discovery projection. The coordinator checks geography, scoped Identity grants and Village assignment ownership before saving publication settings. See [ADR-0021](adr/ADR-0021-citizen-access-and-publication.md).
