INSERT INTO permission (code) VALUES ('kpi.read.latest');
INSERT INTO role_permission (role_code, permission_code) VALUES ('service_owner', 'kpi.read.latest');

CREATE INDEX kpi_ingestion_receipt_asset_recorded_idx
    ON kpi_ingestion_receipt (provider_id, service_id, asset_id, recorded_at DESC, ingested_at DESC, id DESC);
