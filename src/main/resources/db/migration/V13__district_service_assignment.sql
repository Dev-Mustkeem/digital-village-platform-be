INSERT INTO permission (code) VALUES ('service.assign.district');
INSERT INTO role_permission (role_code, permission_code) VALUES ('state_admin', 'service.assign.district');

ALTER TABLE state_service_assignment
    DROP CONSTRAINT state_service_assignment_status_check,
    ADD CONSTRAINT state_service_assignment_status_check CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT state_service_assignment_id_state_key UNIQUE (id, state_id);

ALTER TABLE district ADD CONSTRAINT district_id_state_key UNIQUE (id, state_id);

CREATE TABLE district_service_assignment (
    id uuid PRIMARY KEY,
    state_assignment_id uuid NOT NULL,
    state_id uuid NOT NULL,
    district_id uuid NOT NULL,
    status text NOT NULL CHECK (status = 'ACTIVE'),
    UNIQUE (state_assignment_id, district_id),
    FOREIGN KEY (state_assignment_id, state_id) REFERENCES state_service_assignment(id, state_id),
    FOREIGN KEY (district_id, state_id) REFERENCES district(id, state_id)
);

CREATE TABLE district_service_assignment_event (
    id uuid PRIMARY KEY,
    assignment_id uuid NOT NULL UNIQUE REFERENCES district_service_assignment(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type = 'DISTRICT_SERVICE_ASSIGNED'),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
