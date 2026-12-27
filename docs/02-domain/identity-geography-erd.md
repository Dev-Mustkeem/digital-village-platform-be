# Identity and Geography ERD

**Status:** V2 implements geography, accounts, sessions, roles, permissions and grants. V3 adds geography contacts. V4 adds the bootstrap marker, security events and credential attempt buckets. V5 adds refresh credentials. Blueprint v1.1 §§3.3–3.4, 4, 5 and 10. Related requirements are FR-001 and FR-008.

```mermaid
erDiagram
    STATE ||--o{ DISTRICT : contains
    DISTRICT ||--o{ TALUKA : contains
    TALUKA ||--o{ VILLAGE : contains
    ACCOUNT ||--o{ ACCESS_GRANT : receives
    ROLE ||--o{ ACCESS_GRANT : assigned_as
    ROLE ||--o{ ROLE_PERMISSION : includes
    PERMISSION ||--o{ ROLE_PERMISSION : maps
    ACCOUNT ||--o{ AUTH_SESSION : opens
    AUTH_SESSION ||--o{ REFRESH_CREDENTIAL : rotates
    ACCOUNT ||--o| ADMIN_BOOTSTRAP : initializes
    STATE o|--o{ ACCESS_GRANT : anchors
    DISTRICT o|--o{ ACCESS_GRANT : anchors
    TALUKA o|--o{ ACCESS_GRANT : anchors
    VILLAGE o|--o{ ACCESS_GRANT : anchors
```

## Data dictionary

V6 adds `geography_creation_audit`, owned by Geography. It stores actor UUID, action, target level and UUID, optional immediate parent UUID, outcome, timestamp and request correlation ID. Case-insensitive unique indexes enforce State codes globally and child codes within each immediate parent.

V7 grants `user.create.scope` to `state_admin` and adds `scope_kind` and `scope_anchor_id` to `identity_security_event`. A `DISTRICT_ADMIN_DELEGATED` event must identify the District scope and is written with the account and grant.

V8 grants `user.create.scope` to `district_admin` and `taluka_admin`. The audit constraint requires matching Taluka or Village scope metadata on each new delegation event.

V9 grants `user.create.scope` to `super_admin` for explicit global-to-State delegation. The `STATE_ADMIN_DELEGATED` audit event requires a State scope anchor.

V3 adds an optional `contact_email` to each geography table. The fields store operational contacts independently of identity accounts and grants. See the [development seed](../05-operations/seed-satnavari.md).

IDs are UUIDs unless otherwise noted. Store timestamps in UTC using PostgreSQL `timestamptz`.

| Owner | Table | Columns and constraints |
|---|---|---|
| Geography | `state` | `id` PK, `code`, `name`, `active`. Unique State code |
| Geography | `district` | `id` PK, required `state_id` FK, `code`, `name`, `active`. Unique code within State |
| Geography | `taluka` | `id` PK, required `district_id` FK, `code`, `name`, `active`. Unique code within District |
| Geography | `village` | `id` PK, required `taluka_id` FK, `code`, `name`, `active`. Unique code within Taluka |
| Identity & Access | `account` | `id` PK, unique normalized `login_identifier`, `password_hash`, `status`, `password_change_required`, `authorization_version`, `created_at` |
| Identity & Access | `role`, `permission`, `role_permission` | Role and permission codes are primary keys. The mapping has a composite PK. V2 seeds the five administrative roles with `geography.read` |
| Identity & Access | `access_grant` | `id` PK, required `account_id` and `role_id` FKs, `scope_kind`, nullable `state_id`, `district_id`, `taluka_id`, `village_id`. Check constraint requires exactly the anchor matching a geographic kind or zero anchors for GLOBAL. Unique account-role-scope anchor, including one global grant per account-role pair. Index account lookup |
| Identity & Access | `auth_session` | `id` PK, required `account_id` FK, `created_at`, `expires_at`, nullable `revoked_at`. Index account sessions for revocation |
| Identity & Access | `refresh_credential` | SHA-256 `token_digest` PK, required `session_id` FK, `issued_at`, nullable `consumed_at`. Expiry comes from `auth_session`. Keep consumed digests through session expiry to detect reuse. A partial unique index permits one unconsumed credential per session |
| Identity & Access | `admin_bootstrap` | Singleton row seeded by V4. Lock the row and set `account_id` FK and `completed_at` in the same transaction as the first account and grant |
| Identity & Access | `credential_attempt_bucket` | `bucket_key` PK, `window_start`, `attempts`. Stores fixed-window counters for known account IDs and direct source addresses |
| Identity & Access | `identity_security_event` | `id` PK, event type, actor reference where known, optional subject ID, outcome, correlation ID, `occurred_at`. Append-only. Exclude credentials and tokens |

An access grant binds the role and scope in one record. Each geographic grant stores one anchor. Resolve descendant visibility from authoritative parent FKs, with active status required at each level of the village path in this design. The geographic scope references are proposed database FKs in the monolith. Use restrictive deletion, IDs across the module boundary, and published query contracts for access. If either module is extracted, replace those inter-module constraints through a migration and explicit reference validation.

V2 creates no user accounts, sessions, or geography data. Provider and service grants, POCs, reparenting, deletion, and delegated grant APIs are outside this slice. Confirm login identifier normalization before credential provisioning and audit retention before adding the security event store.
