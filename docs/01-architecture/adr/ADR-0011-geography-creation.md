# ADR-0011 Geography Creation Authority

- Status: Accepted
- Decision owner: Digital Village product and technical owner
- Related requirements: FR-001 and FR-008

## Decision

Grant `geography.create` only through an explicit global `super_admin` grant. Evaluate it from current PostgreSQL grants after session verification. Geography owns valid-parent checks, inserts, and the associated audit event. A State has no parent. Each District, Taluka, or Village requires the correct parent type and an active path to State.

Codes are trimmed, uppercased, and unique case-insensitively across States and within each child level's immediate parent. PostgreSQL enforces uniqueness even for concurrent requests. Create geography as active. Validate and lock the existing parent path for child writes so a concurrent parent change cannot race that insert.

Persist one append-only Geography creation audit record in the same transaction as each successful insert. The record includes actor account ID, action, node level and ID, immediate parent ID when applicable, outcome, timestamp, and request correlation ID. Store UUIDs as references without granting the Geography module access to Identity persistence.

## Consequences and rollout

V6 adds audit storage and uniqueness constraints and assigns the new permission to the global role. The migration fails if existing codes collide case-insensitively within a parent. Review and resolve such data conflicts explicitly before retrying. Failed and denied requests do not write successful mutation audit events.

See the [creation contracts](../../03-api/geography-create.md). Revisit separate permissions and audit workflows before adding edits, deactivation, reparenting, or delegated administration.
