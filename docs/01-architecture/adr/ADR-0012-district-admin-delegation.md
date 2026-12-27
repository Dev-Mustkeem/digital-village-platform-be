# ADR-0012 Immediate Child Administrator Delegation

- Status: Accepted
- Related requirements: FR-001 and FR-008
- Decision owner: Digital Village technical owner

## Decision

Permit immediate-child delegation across Global → State → District → Taluka → Village. Global-to-State requires `user.create.scope` on an explicit global `super_admin` grant. Lower levels require that permission on the immediate parent grant. Account, child grant, and audit event commit together. Requests for another target role are forbidden. Missing, inactive, and out-of-scope targets share a concealed 404 per level.

Identity & Access owns the account and grant checks. Geography owns active ancestry and resolves the child under the caller's eligible immediate-parent IDs. An application-level coordinator composes the two contracts. The Geography module does not query Identity tables, and Identity does not query Geography tables. Lock the applicable grants and stored ancestry through the transaction.

Generate a high-entropy temporary password and return it once over TLS with caching disabled. Persist only its Argon2id hash and require a first-use password change. The authorized creator is responsible for secure delivery to the named District administrator.

## Rollout

Flyway V7 adds the State admin permission and District audit scope metadata. V8 adds District and Taluka admin delegation permissions and audit constraints. V9 adds the global grant mapping and State audit constraint. Grants gain delegation only for their immediate child level. See the [State](../../03-api/state-admin-provisioning.md), [District](../../03-api/district-admin-provisioning.md), and [Taluka and Village](../../03-api/taluka-village-admin-provisioning.md) contracts. Village user management remains a separate decision.
