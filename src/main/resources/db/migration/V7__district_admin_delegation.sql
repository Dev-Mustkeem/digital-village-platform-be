INSERT INTO permission (code) VALUES ('user.create.scope');
INSERT INTO role_permission (role_code, permission_code) VALUES ('state_admin', 'user.create.scope');

ALTER TABLE identity_security_event
    ADD COLUMN scope_kind text,
    ADD COLUMN scope_anchor_id uuid,
    ADD CONSTRAINT district_delegation_audit_scope CHECK (
        event_type <> 'DISTRICT_ADMIN_DELEGATED'
        OR (scope_kind IS NOT DISTINCT FROM 'DISTRICT' AND scope_anchor_id IS NOT NULL)
    );
