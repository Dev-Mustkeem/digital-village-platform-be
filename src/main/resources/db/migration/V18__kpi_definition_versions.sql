INSERT INTO permission (code) VALUES ('kpi.definition.read'), ('kpi.definition.write'), ('kpi.definition.approve');
INSERT INTO role_permission (role_code, permission_code)
VALUES ('service_owner', 'kpi.definition.read'), ('service_owner', 'kpi.definition.write'),
       ('super_admin', 'kpi.definition.read'), ('super_admin', 'kpi.definition.approve');

CREATE TABLE kpi_definition (
    id uuid PRIMARY KEY,
    service_id uuid NOT NULL REFERENCES catalog_service(id),
    code text NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    UNIQUE (service_id, code)
);

CREATE TABLE kpi_definition_version (
    id uuid PRIMARY KEY,
    definition_id uuid NOT NULL REFERENCES kpi_definition(id),
    version_number integer NOT NULL CHECK (version_number > 0),
    schema_content jsonb NOT NULL CHECK (jsonb_typeof(schema_content) = 'object'),
    status text NOT NULL CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED')),
    effective_from timestamptz,
    CHECK ((status = 'APPROVED') = (effective_from IS NOT NULL)),
    UNIQUE (definition_id, version_number)
);

CREATE UNIQUE INDEX kpi_definition_effective_version_idx
    ON kpi_definition_version (definition_id, effective_from DESC) WHERE status = 'APPROVED';

CREATE FUNCTION enforce_kpi_version_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.definition_id IS DISTINCT FROM OLD.definition_id
        OR NEW.version_number IS DISTINCT FROM OLD.version_number
        OR NEW.schema_content IS DISTINCT FROM OLD.schema_content THEN
        RAISE EXCEPTION 'KPI definition version content is immutable' USING ERRCODE = '23514';
    END IF;
    IF NOT ((OLD.status = 'DRAFT' AND NEW.status = 'SUBMITTED')
        OR (OLD.status = 'SUBMITTED' AND NEW.status = 'APPROVED')) THEN
        RAISE EXCEPTION 'Invalid KPI definition version transition' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER kpi_version_transition_guard BEFORE UPDATE ON kpi_definition_version
    FOR EACH ROW EXECUTE FUNCTION enforce_kpi_version_transition();

CREATE TABLE kpi_definition_event (
    id uuid PRIMARY KEY,
    version_id uuid NOT NULL REFERENCES kpi_definition_version(id),
    actor_account_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type IN ('KPI_VERSION_DRAFTED', 'KPI_VERSION_SUBMITTED', 'KPI_VERSION_APPROVED')),
    correlation_id text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (version_id, event_type)
);
