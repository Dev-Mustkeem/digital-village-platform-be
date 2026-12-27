ALTER TABLE village_service_assignment
    DROP CONSTRAINT village_service_assignment_status_check,
    ADD CONSTRAINT village_service_assignment_status_check CHECK (status IN ('ACTIVE', 'SUSPENDED'));

CREATE VIEW service_assignment_lifecycle AS
SELECT 'state' AS level, s.id, s.service_id, s.revision_id, s.id AS root_id,
       NULL::uuid AS district_ancestor_id, NULL::uuid AS taluka_ancestor_id,
       NULL::uuid AS parent_id, s.state_id AS target_id, NULL::uuid AS scope_id,
       s.status, true AS ancestors_active
FROM state_service_assignment s
UNION ALL
SELECT 'district', d.id, s.service_id, s.revision_id, s.id,
       NULL::uuid, NULL::uuid, s.id, d.district_id, d.state_id, d.status, s.status = 'ACTIVE'
FROM district_service_assignment d
JOIN state_service_assignment s ON s.id = d.state_assignment_id
UNION ALL
SELECT 'taluka', t.id, s.service_id, s.revision_id, s.id,
       d.id, NULL::uuid, d.id, t.taluka_id, t.district_id, t.status,
       s.status = 'ACTIVE' AND d.status = 'ACTIVE'
FROM taluka_service_assignment t
JOIN district_service_assignment d ON d.id = t.district_assignment_id
JOIN state_service_assignment s ON s.id = d.state_assignment_id
UNION ALL
SELECT 'village', v.id, s.service_id, s.revision_id, s.id,
       d.id, t.id, t.id, v.village_id, v.taluka_id, v.status,
       s.status = 'ACTIVE' AND d.status = 'ACTIVE' AND t.status = 'ACTIVE'
FROM village_service_assignment v
JOIN taluka_service_assignment t ON t.id = v.taluka_assignment_id
JOIN district_service_assignment d ON d.id = t.district_assignment_id
JOIN state_service_assignment s ON s.id = d.state_assignment_id;

DO $$
DECLARE
    assignment_level text;
    event_table text;
BEGIN
    FOREACH assignment_level IN ARRAY ARRAY['state', 'district', 'taluka', 'village']
    LOOP
        event_table := assignment_level || '_service_assignment_event';
        EXECUTE format('ALTER TABLE %I
            DROP CONSTRAINT %I,
            DROP CONSTRAINT %I,
            ADD COLUMN transition_version integer NOT NULL DEFAULT 0,
            ADD COLUMN reason text,
            ADD COLUMN previous_status text,
            ADD COLUMN resulting_status text,
            ADD COLUMN target_id uuid,
            ADD COLUMN parent_assignment_id uuid,
            ADD UNIQUE (assignment_id, transition_version)',
            event_table, event_table || '_assignment_id_key', event_table || '_event_type_check');
        EXECUTE format('ALTER TABLE %I ADD CHECK (
            (transition_version = 0 AND event_type = %L) OR
            (transition_version > 0 AND target_id IS NOT NULL AND reason IS NOT NULL
                AND char_length(reason) BETWEEN 1 AND 500
                AND previous_status IS NOT NULL AND resulting_status IS NOT NULL
                AND ((event_type = %L AND previous_status = ''ACTIVE'' AND resulting_status = ''SUSPENDED'')
                     OR (event_type = %L AND previous_status = ''SUSPENDED'' AND resulting_status = ''ACTIVE''))))',
            event_table, upper(assignment_level) || '_SERVICE_ASSIGNED',
            upper(assignment_level) || '_SERVICE_ASSIGNMENT_SUSPENDED',
            upper(assignment_level) || '_SERVICE_ASSIGNMENT_REACTIVATED');
    END LOOP;
END
$$;
