INSERT INTO permission (code)
VALUES ('service.read'), ('asset.read'), ('integration.key.read'), ('kpi.receipt.read');

INSERT INTO role_permission (role_code, permission_code)
VALUES ('service_owner', 'service.read'), ('service_owner', 'asset.read'),
       ('service_owner', 'integration.key.read'), ('service_owner', 'kpi.receipt.read');

CREATE INDEX integration_api_key_service_created_idx
    ON integration_api_key (provider_id, service_id, created_at DESC, id DESC);

CREATE INDEX kpi_ingestion_receipt_service_ingested_idx
    ON kpi_ingestion_receipt (provider_id, service_id, ingested_at DESC, id DESC);
