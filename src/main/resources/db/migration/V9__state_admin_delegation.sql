INSERT INTO role_permission (role_code, permission_code)
VALUES ('super_admin', 'user.create.scope');

ALTER TABLE identity_security_event
    ADD CONSTRAINT state_delegation_audit_scope CHECK (
        event_type <> 'STATE_ADMIN_DELEGATED'
        OR (scope_kind IS NOT DISTINCT FROM 'STATE' AND scope_anchor_id IS NOT NULL)
    );
