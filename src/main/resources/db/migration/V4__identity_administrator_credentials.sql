CREATE TABLE admin_bootstrap (
    singleton boolean PRIMARY KEY CHECK (singleton),
    account_id uuid REFERENCES account(id),
    completed_at timestamptz,
    CHECK ((account_id IS NULL) = (completed_at IS NULL))
);

INSERT INTO admin_bootstrap (singleton) VALUES (true);

CREATE TABLE identity_security_event (
    id uuid PRIMARY KEY,
    event_type text NOT NULL,
    subject_id uuid REFERENCES account(id),
    actor_reference text NOT NULL,
    outcome text NOT NULL,
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE credential_attempt_bucket (
    bucket_key text PRIMARY KEY,
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0)
);
