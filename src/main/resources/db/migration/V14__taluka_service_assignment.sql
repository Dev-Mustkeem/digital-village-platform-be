INSERT INTO permission (code) VALUES ('service.assign.taluka');
INSERT INTO role_permission (role_code, permission_code) VALUES ('district_admin', 'service.assign.taluka');

ALTER TABLE district_service_assignment
    DROP CONSTRAINT district_service_assignment_status_check,
    ADD CONSTRAINT district_service_assignment_status_check CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT district_service_assignment_id_district_key UNIQUE (id, district_id);

ALTER TABLE taluka ADD CONSTRAINT taluka_id_district_key UNIQUE (id, district_id);

CREATE TABLE taluka_service_assignment (
    id uuid PRIMARY KEY,
    district_assignment_id uuid NOT NULL,
    district_id uuid NOT NULL,
    taluka_id uuid NOT NULL,
    status text NOT NULL CHECK (status = 'ACTIVE'),
    UNIQUE (district_assignment_id, taluka_id),
    FOREIGN KEY (district_assignment_id, district_id) REFERENCES district_service_assignment(id, district_id),
    FOREIGN KEY (taluka_id, district_id) REFERENCES taluka(id, district_id)
);

CREATE TABLE taluka_service_assignment_event (
    id uuid PRIMARY KEY,
    assignment_id uuid NOT NULL UNIQUE REFERENCES taluka_service_assignment(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type = 'TALUKA_SERVICE_ASSIGNED'),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
