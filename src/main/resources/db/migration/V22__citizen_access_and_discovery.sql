INSERT INTO role (code) VALUES ('citizen');
INSERT INTO permission (code) VALUES ('citizen.self.read'), ('citizen.service.publish');
INSERT INTO role_permission (role_code, permission_code)
VALUES ('citizen', 'citizen.self.read'), ('super_admin', 'citizen.service.publish');

CREATE TABLE citizen_access_grant (
    account_id uuid PRIMARY KEY REFERENCES account(id),
    role_code text NOT NULL DEFAULT 'citizen' REFERENCES role(code) CHECK (role_code = 'citizen')
);

CREATE TABLE citizen_profile (
    account_id uuid PRIMARY KEY REFERENCES citizen_access_grant(account_id),
    selected_village_id uuid NOT NULL REFERENCES village(id),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE TABLE citizen_service_settings (
    assignment_id uuid PRIMARY KEY REFERENCES village_service_assignment(id),
    public_name text NOT NULL CHECK (char_length(public_name) BETWEEN 1 AND 160),
    public_summary text CHECK (char_length(public_summary) BETWEEN 1 AND 500),
    published boolean NOT NULL,
    booking_enabled boolean NOT NULL,
    CHECK (published OR NOT booking_enabled)
);

CREATE TABLE citizen_service_settings_event (
    id uuid PRIMARY KEY,
    assignment_id uuid NOT NULL REFERENCES citizen_service_settings(assignment_id),
    actor_account_id uuid NOT NULL REFERENCES account(id),
    public_name text NOT NULL,
    public_summary text,
    published boolean NOT NULL,
    booking_enabled boolean NOT NULL,
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX village_assignment_discovery_idx ON village_service_assignment (village_id, id);
CREATE INDEX asset_village_readiness_idx ON asset (provider_id, service_id, village_id) WHERE status = 'ACTIVE';

CREATE VIEW citizen_visible_village_service AS
SELECT va.id AS assignment_id, va.village_id, settings.public_name, settings.public_summary,
       settings.booking_enabled, EXISTS (
           SELECT 1 FROM asset a
           WHERE a.provider_id = service.provider_id AND a.service_id = service.id
             AND a.village_id = va.village_id AND a.status = 'ACTIVE'
       ) AS has_active_asset
FROM citizen_service_settings settings
JOIN village_service_assignment va ON va.id = settings.assignment_id
JOIN taluka_service_assignment ta ON ta.id = va.taluka_assignment_id
JOIN district_service_assignment da ON da.id = ta.district_assignment_id
JOIN state_service_assignment sa ON sa.id = da.state_assignment_id
JOIN village v ON v.id = va.village_id
JOIN taluka t ON t.id = v.taluka_id
JOIN district d ON d.id = t.district_id
JOIN state s ON s.id = d.state_id
JOIN catalog_service service ON service.id = sa.service_id
JOIN provider p ON p.id = service.provider_id
JOIN service_revision r ON r.service_id = sa.service_id AND r.id = sa.revision_id
WHERE settings.published
  AND va.status = 'ACTIVE' AND ta.status = 'ACTIVE' AND da.status = 'ACTIVE' AND sa.status = 'ACTIVE'
  AND v.active AND t.active AND d.active AND s.active
  AND p.status = 'ACTIVE' AND r.status = 'APPROVED';
