CREATE TABLE state (
    id uuid PRIMARY KEY,
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    active boolean NOT NULL
);

CREATE TABLE district (
    id uuid PRIMARY KEY,
    state_id uuid NOT NULL REFERENCES state(id),
    code text NOT NULL,
    name text NOT NULL,
    active boolean NOT NULL,
    UNIQUE (state_id, code)
);

CREATE TABLE taluka (
    id uuid PRIMARY KEY,
    district_id uuid NOT NULL REFERENCES district(id),
    code text NOT NULL,
    name text NOT NULL,
    active boolean NOT NULL,
    UNIQUE (district_id, code)
);

CREATE TABLE village (
    id uuid PRIMARY KEY,
    taluka_id uuid NOT NULL REFERENCES taluka(id),
    code text NOT NULL,
    name text NOT NULL,
    active boolean NOT NULL,
    UNIQUE (taluka_id, code)
);

CREATE TABLE account (
    id uuid PRIMARY KEY,
    login_identifier text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    status text NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    password_change_required boolean NOT NULL,
    authorization_version bigint NOT NULL DEFAULT 0 CHECK (authorization_version >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE role (code text PRIMARY KEY);
CREATE TABLE permission (code text PRIMARY KEY);
CREATE TABLE role_permission (
    role_code text NOT NULL REFERENCES role(code),
    permission_code text NOT NULL REFERENCES permission(code),
    PRIMARY KEY (role_code, permission_code)
);

CREATE TABLE access_grant (
    id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES account(id),
    role_code text NOT NULL REFERENCES role(code),
    scope_kind text NOT NULL,
    state_id uuid REFERENCES state(id),
    district_id uuid REFERENCES district(id),
    taluka_id uuid REFERENCES taluka(id),
    village_id uuid REFERENCES village(id),
    CHECK (
        (role_code = 'super_admin' AND scope_kind = 'GLOBAL' AND num_nonnulls(state_id, district_id, taluka_id, village_id) = 0)
        OR (role_code = 'state_admin' AND scope_kind = 'STATE' AND state_id IS NOT NULL AND num_nonnulls(state_id, district_id, taluka_id, village_id) = 1)
        OR (role_code = 'district_admin' AND scope_kind = 'DISTRICT' AND district_id IS NOT NULL AND num_nonnulls(state_id, district_id, taluka_id, village_id) = 1)
        OR (role_code = 'taluka_admin' AND scope_kind = 'TALUKA' AND taluka_id IS NOT NULL AND num_nonnulls(state_id, district_id, taluka_id, village_id) = 1)
        OR (role_code = 'village_admin' AND scope_kind = 'VILLAGE' AND village_id IS NOT NULL AND num_nonnulls(state_id, district_id, taluka_id, village_id) = 1)
    ),
    UNIQUE NULLS NOT DISTINCT (account_id, role_code, scope_kind, state_id, district_id, taluka_id, village_id)
);

CREATE TABLE auth_session (
    id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES account(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > created_at)
);

CREATE INDEX auth_session_account_idx ON auth_session (account_id);

INSERT INTO permission (code) VALUES ('geography.read');
INSERT INTO role (code) VALUES ('super_admin'), ('state_admin'), ('district_admin'), ('taluka_admin'), ('village_admin');
INSERT INTO role_permission (role_code, permission_code)
SELECT code, 'geography.read' FROM role;
