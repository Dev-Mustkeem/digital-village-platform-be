# ADR-0016 Village Asset Registration

- Status — Accepted for the initial registry slice
- Related requirement — FR-004

The blueprint defines explicit Village placement, ownership by one provider and service, and a valid service-assignment path at registration. It gives service owners authority over their service assets. The first write requires `asset.create` on the caller's active `service_owner` grant for the provider in the route. Catalog verifies that the provider owns the service. The registration coordinator verifies that the service has an active Village assignment under active Taluka, District, and State assignments and that the approved pinned revision and geography are eligible.

The Asset module owns the asset and registration audit event. PostgreSQL enforces the provider-service relationship through a composite foreign key and the primary Village through a required foreign key. The external code is trimmed, case-sensitive, and unique by provider and service across all Villages. It is distinct from the internal asset UUID. The asset and audit event commit together. The audit records the qualifying Village assignment, actor, timestamp, and request correlation ID.

Registration shares the State assignment root lock with other assignment readers. Lifecycle changes take a conflicting lock on that root. Registration rechecks coverage after acquiring the shared lock and holds the active geography and pinned revision through commit.

Each registered asset starts as `ACTIVE`. Service operational readiness also requires the configuration specified by the blueprint. Provider-defined category codes support the first slice. Standard taxonomy, person-linked records, privacy classification, precise location and metadata, relocation, lifecycle transitions, and public views require separate decisions. See the [asset model](../../02-domain/asset-registry-model.md) and [API contract](../../03-api/village-asset-registration.md).
