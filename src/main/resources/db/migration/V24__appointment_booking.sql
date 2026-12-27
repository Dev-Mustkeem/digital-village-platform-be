INSERT INTO permission (code) VALUES ('appointment.slot.create');
INSERT INTO role_permission (role_code, permission_code)
VALUES ('service_owner', 'appointment.slot.create');

CREATE TABLE appointment_slot (
    id uuid PRIMARY KEY,
    village_assignment_id uuid NOT NULL REFERENCES village_service_assignment(id),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    created_by uuid NOT NULL REFERENCES account(id),
    correlation_id text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    CHECK (ends_at > starts_at),
    CHECK (ends_at <= starts_at + INTERVAL '24 hours'),
    UNIQUE (village_assignment_id, starts_at, ends_at)
);

CREATE TABLE appointment_booking (
    id uuid PRIMARY KEY,
    slot_id uuid NOT NULL UNIQUE REFERENCES appointment_slot(id),
    citizen_account_id uuid NOT NULL REFERENCES citizen_access_grant(account_id),
    correlation_id text NOT NULL,
    booked_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX appointment_slot_assignment_time_idx
    ON appointment_slot (village_assignment_id, starts_at, id);
CREATE INDEX appointment_booking_citizen_idx
    ON appointment_booking (citizen_account_id, booked_at DESC);
