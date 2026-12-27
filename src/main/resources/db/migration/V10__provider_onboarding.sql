CREATE TABLE provider (
    id uuid PRIMARY KEY,
    legal_name text NOT NULL,
    registration_authority text NOT NULL CHECK (registration_authority ~ '^[A-Z]{2}-[A-Z0-9][A-Z0-9-]{0,28}$'),
    registration_number text NOT NULL CHECK (registration_number ~ '^[A-Z0-9][A-Z0-9./-]{0,63}$'),
    contact_name text NOT NULL,
    contact_email text NOT NULL,
    contact_phone text,
    owner_email text NOT NULL,
    status text NOT NULL CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE')),
    onboarded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    activated_at timestamptz,
    activated_by uuid,
    UNIQUE (registration_authority, registration_number),
    CHECK ((status = 'ACTIVE' AND activated_at IS NOT NULL AND activated_by IS NOT NULL)
        OR (status = 'PENDING_VERIFICATION' AND activated_at IS NULL AND activated_by IS NULL))
);

CREATE TABLE provider_audit_event (
    id uuid PRIMARY KEY,
    provider_id uuid NOT NULL REFERENCES provider(id),
    event_type text NOT NULL CHECK (event_type IN ('PROVIDER_ONBOARDED', 'PROVIDER_ACTIVATED')),
    actor_account_id uuid NOT NULL,
    owner_account_id uuid,
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (provider_id, event_type),
    CHECK ((event_type = 'PROVIDER_ACTIVATED') = (owner_account_id IS NOT NULL))
);

INSERT INTO role (code) VALUES ('service_owner');
INSERT INTO permission (code) VALUES ('provider.onboard'), ('provider.activate'), ('provider.read');
INSERT INTO role_permission (role_code, permission_code)
VALUES ('super_admin', 'provider.onboard'), ('super_admin', 'provider.activate'),
       ('super_admin', 'provider.read'), ('service_owner', 'provider.read');

CREATE TABLE provider_access_grant (
    provider_id uuid PRIMARY KEY REFERENCES provider(id),
    account_id uuid NOT NULL UNIQUE REFERENCES account(id),
    role_code text NOT NULL REFERENCES role(code) CHECK (role_code = 'service_owner'),
    granted_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
