INSERT INTO permission (code) VALUES ('geography.create');
INSERT INTO role_permission (role_code, permission_code) VALUES ('super_admin', 'geography.create');

CREATE UNIQUE INDEX state_code_casefold_idx ON state (upper(code));
CREATE UNIQUE INDEX district_code_casefold_idx ON district (state_id, upper(code));
CREATE UNIQUE INDEX taluka_code_casefold_idx ON taluka (district_id, upper(code));
CREATE UNIQUE INDEX village_code_casefold_idx ON village (taluka_id, upper(code));

CREATE TABLE geography_creation_audit (
    id uuid PRIMARY KEY,
    actor_account_id uuid NOT NULL,
    action text NOT NULL CHECK (action = 'GEOGRAPHY_CREATED'),
    target_level text NOT NULL CHECK (target_level IN ('STATE', 'DISTRICT', 'TALUKA', 'VILLAGE')),
    target_id uuid NOT NULL UNIQUE,
    parent_id uuid,
    outcome text NOT NULL CHECK (outcome = 'SUCCESS'),
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    correlation_id text NOT NULL,
    CHECK ((target_level = 'STATE') = (parent_id IS NULL))
);
