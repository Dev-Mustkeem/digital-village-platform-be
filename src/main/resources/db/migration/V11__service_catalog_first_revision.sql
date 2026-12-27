INSERT INTO permission (code) VALUES ('service.create'), ('service.submit'), ('service.approve');
INSERT INTO role_permission (role_code, permission_code)
VALUES ('service_owner', 'service.create'), ('service_owner', 'service.submit'), ('super_admin', 'service.approve');

CREATE TABLE catalog_service (
    id uuid PRIMARY KEY,
    provider_id uuid NOT NULL REFERENCES provider(id),
    code text NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_-]{0,31}$'),
    UNIQUE (provider_id, code)
);

CREATE TABLE service_revision (
    id uuid PRIMARY KEY,
    service_id uuid NOT NULL REFERENCES catalog_service(id),
    revision_number integer NOT NULL CHECK (revision_number > 0),
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 160),
    description text CHECK (description IS NULL OR char_length(description) <= 2000),
    status text NOT NULL CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED')),
    UNIQUE (service_id, revision_number)
);

CREATE TABLE service_catalog_audit_event (
    id uuid PRIMARY KEY,
    revision_id uuid NOT NULL REFERENCES service_revision(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type IN ('SERVICE_DRAFT_CREATED', 'SERVICE_SUBMITTED', 'SERVICE_APPROVED')),
    resulting_status text NOT NULL,
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (revision_id, event_type),
    CHECK ((event_type = 'SERVICE_DRAFT_CREATED' AND resulting_status = 'DRAFT')
        OR (event_type = 'SERVICE_SUBMITTED' AND resulting_status = 'SUBMITTED')
        OR (event_type = 'SERVICE_APPROVED' AND resulting_status = 'APPROVED'))
);
