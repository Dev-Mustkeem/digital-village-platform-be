# ADR-0015 Hierarchical Service Assignment

- Status: Accepted for the first Service Assignment workflow
- Related requirements: FR-003 and FR-008

The first assignment is at State level. It requires `service.assign.state` on an explicit global `super_admin` grant, an active owning Provider, an approved Catalog revision, and an active State. The State assignment starts as `ACTIVE` and holds the exact approved revision UUID. The transaction locks the validated permission, Provider, revision and State. Service Assignment owns the insert and its audit event.

One service can have one State assignment per State. PostgreSQL enforces that uniqueness and ties the revision to its service. Assignment and its `STATE_SERVICE_ASSIGNED` event commit together.

District assignment requires `service.assign.district` on an explicit State admin grant. Resolve active, in-scope District ancestry before inspecting the provider or service. Lock the matching State assignment for this service and require it to be active. Store the parent relationship and inherit its pinned revision. The District assignment and audit event commit together. V13 permits storing a suspended State assignment for eligibility checks.

Taluka assignment requires `service.assign.taluka` on an explicit District admin grant. Verify the active Taluka's District and State within the grant before looking up the provider or service. Require an active District assignment for the same service under an active State assignment and hold shared locks on both through commit. The Taluka inherits the pinned revision. V14 enforces shared District identity with composite foreign keys and commits the assignment with its `TALUKA_SERVICE_ASSIGNED` event. It permits storing a suspended District assignment for eligibility checks.

Village assignment requires `service.assign.village` on an explicit Taluka admin grant. Resolve active in-scope Village ancestry before looking up the provider or service. Lock the matching Taluka, District and State assignments in active status through commit. The Village inherits the pinned revision. V15 permits storing a suspended Taluka assignment, enforces shared Taluka identity with composite foreign keys, and commits the Village assignment with its `VILLAGE_SERVICE_ASSIGNED` event. Operational readiness remains open.

Both suspension and reactivation use the existing level-specific assignment grant on the selected assignment. A global super admin manages State assignments, a State admin manages District assignments in scope, a District admin manages Taluka assignments in scope, and a Taluka admin manages Village assignments in scope. This authority includes descendants in the selected service branch. The preview returns affected descendants and an `ETag` that the caller confirms via `If-Match`. Suspension applies child-first. Reactivation applies parent-first and includes previously independent suspensions. Reactivation requires active assignment ancestry outside the selected branch, active affected geography, an active provider, and the exact pinned approved revision. Suspension remains available when geography or a provider is inactive.

V16 serializes lifecycle writes at the State assignment root. Creation holds a shared lock on the same root. The cascade rechecks the preview under the write lock and commits every affected status and audit event together. Each change preserves the assignment identity and appends a versioned event with the initiating actor, target, parent, reason, correlation ID, timestamp and both statuses. A request with no remaining changes returns a conflict. See the [lifecycle API](../../03-api/service-assignment-lifecycle.md).

Each level requires an explicit assignment. See the [State API](../../03-api/state-service-assignment.md), [District API](../../03-api/district-service-assignment.md), [Taluka API](../../03-api/taluka-service-assignment.md), and [Village API](../../03-api/village-service-assignment.md).
