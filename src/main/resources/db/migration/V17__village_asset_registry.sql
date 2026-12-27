INSERT INTO permission (code) VALUES ('asset.create');
INSERT INTO role_permission (role_code, permission_code) VALUES ('service_owner', 'asset.create');

ALTER TABLE catalog_service ADD CONSTRAINT catalog_service_provider_id_id_key UNIQUE (provider_id, id);

CREATE TABLE asset (
    id uuid PRIMARY KEY,
    provider_id uuid NOT NULL,
    service_id uuid NOT NULL,
    village_id uuid NOT NULL REFERENCES village(id),
    external_asset_code text COLLATE "C" NOT NULL CHECK (external_asset_code ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$'),
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 160),
    category text NOT NULL CHECK (category ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$'),
    status text NOT NULL CHECK (status = 'ACTIVE'),
    FOREIGN KEY (provider_id, service_id) REFERENCES catalog_service(provider_id, id),
    UNIQUE (provider_id, service_id, external_asset_code)
);

CREATE TABLE asset_registration_event (
    id uuid PRIMARY KEY,
    asset_id uuid NOT NULL UNIQUE REFERENCES asset(id),
    village_assignment_id uuid NOT NULL REFERENCES village_service_assignment(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type = 'ASSET_REGISTERED'),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
