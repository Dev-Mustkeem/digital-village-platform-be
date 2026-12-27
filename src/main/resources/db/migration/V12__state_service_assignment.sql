INSERT INTO permission (code) VALUES ('service.assign.state');
INSERT INTO role_permission (role_code, permission_code) VALUES ('super_admin', 'service.assign.state');

ALTER TABLE service_revision ADD CONSTRAINT service_revision_service_id_key UNIQUE (service_id, id);

CREATE TABLE state_service_assignment (
    id uuid PRIMARY KEY,
    service_id uuid NOT NULL,
    revision_id uuid NOT NULL,
    state_id uuid NOT NULL REFERENCES state(id),
    status text NOT NULL CHECK (status = 'ACTIVE'),
    UNIQUE (service_id, state_id),
    FOREIGN KEY (service_id, revision_id) REFERENCES service_revision(service_id, id)
);

CREATE TABLE state_service_assignment_event (
    id uuid PRIMARY KEY,
    assignment_id uuid NOT NULL UNIQUE REFERENCES state_service_assignment(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type = 'STATE_SERVICE_ASSIGNED'),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
