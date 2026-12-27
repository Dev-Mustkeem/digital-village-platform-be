INSERT INTO role_permission (role_code, permission_code)
VALUES ('district_admin', 'user.create.scope'), ('taluka_admin', 'user.create.scope');

ALTER TABLE identity_security_event
    ADD CONSTRAINT taluka_village_delegation_audit_scope CHECK (
        event_type NOT IN ('TALUKA_ADMIN_DELEGATED', 'VILLAGE_ADMIN_DELEGATED')
        OR (scope_kind IS NOT DISTINCT FROM replace(event_type, '_ADMIN_DELEGATED', '')
            AND scope_anchor_id IS NOT NULL)
    );
