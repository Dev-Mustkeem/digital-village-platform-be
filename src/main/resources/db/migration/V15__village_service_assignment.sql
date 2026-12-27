INSERT INTO permission (code) VALUES ('service.assign.village');
INSERT INTO role_permission (role_code, permission_code) VALUES ('taluka_admin', 'service.assign.village');

ALTER TABLE taluka_service_assignment
    DROP CONSTRAINT taluka_service_assignment_status_check,
    ADD CONSTRAINT taluka_service_assignment_status_check CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT taluka_service_assignment_id_taluka_key UNIQUE (id, taluka_id);

ALTER TABLE village ADD CONSTRAINT village_id_taluka_key UNIQUE (id, taluka_id);

CREATE TABLE village_service_assignment (
    id uuid PRIMARY KEY,
    taluka_assignment_id uuid NOT NULL,
    taluka_id uuid NOT NULL,
    village_id uuid NOT NULL,
    status text NOT NULL CHECK (status = 'ACTIVE'),
    UNIQUE (taluka_assignment_id, village_id),
    FOREIGN KEY (taluka_assignment_id, taluka_id) REFERENCES taluka_service_assignment(id, taluka_id),
    FOREIGN KEY (village_id, taluka_id) REFERENCES village(id, taluka_id)
);

CREATE TABLE village_service_assignment_event (
    id uuid PRIMARY KEY,
    assignment_id uuid NOT NULL UNIQUE REFERENCES village_service_assignment(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type = 'VILLAGE_SERVICE_ASSIGNED'),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
