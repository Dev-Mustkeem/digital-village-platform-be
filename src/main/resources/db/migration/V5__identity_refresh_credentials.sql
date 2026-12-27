CREATE TABLE refresh_credential (
    token_digest bytea PRIMARY KEY CHECK (octet_length(token_digest) = 32),
    session_id uuid NOT NULL REFERENCES auth_session(id),
    issued_at timestamptz NOT NULL,
    consumed_at timestamptz
);

CREATE INDEX refresh_credential_session_idx ON refresh_credential (session_id);
CREATE UNIQUE INDEX refresh_credential_current_idx ON refresh_credential (session_id) WHERE consumed_at IS NULL;
