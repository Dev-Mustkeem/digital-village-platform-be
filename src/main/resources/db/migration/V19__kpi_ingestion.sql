INSERT INTO permission (code) VALUES ('integration.key.manage');
INSERT INTO role_permission (role_code, permission_code) VALUES ('service_owner', 'integration.key.manage');

CREATE TABLE integration_api_key (
    id uuid PRIMARY KEY,
    provider_id uuid NOT NULL,
    service_id uuid NOT NULL,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    secret_hash bytea NOT NULL CHECK (octet_length(secret_hash) = 32),
    operation text NOT NULL DEFAULT 'kpi.ingest' CHECK (operation = 'kpi.ingest'),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    last_used_at timestamptz,
    CHECK (expires_at > created_at),
    UNIQUE (id, provider_id, service_id),
    FOREIGN KEY (provider_id, service_id) REFERENCES catalog_service(provider_id, id)
);

CREATE TABLE integration_api_key_event (
    id uuid PRIMARY KEY,
    key_id uuid NOT NULL REFERENCES integration_api_key(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type IN ('API_KEY_CREATED', 'API_KEY_REVOKED')),
    reason text,
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (key_id, event_type)
);

CREATE TABLE kpi_ingestion_rate (
    provider_id uuid NOT NULL,
    service_id uuid NOT NULL,
    window_start timestamptz NOT NULL,
    requests integer NOT NULL CHECK (requests > 0),
    PRIMARY KEY (provider_id, service_id),
    FOREIGN KEY (provider_id, service_id) REFERENCES catalog_service(provider_id, id)
);

ALTER TABLE asset ADD CONSTRAINT asset_ingestion_scope_key UNIQUE (id, provider_id, service_id, village_id);

CREATE TABLE kpi_ingestion_receipt (
    id uuid PRIMARY KEY,
    provider_id uuid NOT NULL,
    service_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    village_id uuid NOT NULL,
    credential_id uuid NOT NULL,
    idempotency_key text COLLATE "C" NOT NULL CHECK (char_length(idempotency_key) BETWEEN 1 AND 128),
    payload_hash bytea NOT NULL CHECK (octet_length(payload_hash) = 32),
    recorded_at timestamptz NOT NULL,
    ingested_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    reading_count integer NOT NULL CHECK (reading_count BETWEEN 1 AND 100),
    correlation_id text NOT NULL,
    UNIQUE (provider_id, service_id, idempotency_key),
    FOREIGN KEY (credential_id, provider_id, service_id) REFERENCES integration_api_key(id, provider_id, service_id),
    FOREIGN KEY (asset_id, provider_id, service_id, village_id) REFERENCES asset(id, provider_id, service_id, village_id)
);

CREATE TABLE kpi_reading (
    receipt_id uuid NOT NULL REFERENCES kpi_ingestion_receipt(id),
    definition_version_id uuid NOT NULL REFERENCES kpi_definition_version(id),
    value jsonb NOT NULL CHECK (jsonb_typeof(value) IN ('number', 'string', 'boolean')),
    unit text,
    PRIMARY KEY (receipt_id, definition_version_id)
);

CREATE TABLE kpi_ingestion_outbox (
    id uuid PRIMARY KEY,
    receipt_id uuid NOT NULL UNIQUE REFERENCES kpi_ingestion_receipt(id),
    event_type text NOT NULL CHECK (event_type = 'KPI_READINGS_ACCEPTED'),
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
