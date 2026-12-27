package com.digitalvillage.serviceassignment.application;

import java.util.List;
import java.util.UUID;

import com.digitalvillage.serviceassignment.application.TalukaAssignmentDirectory.TalukaAssignment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists Village assignments and their audit events. */
@Repository
public class VillageAssignmentDirectory {
	private static final String ACTIVE_COVERAGE = """
			SELECT v.id, s.revision_id FROM village_service_assignment v
			JOIN taluka_service_assignment t ON t.id = v.taluka_assignment_id
			JOIN district_service_assignment d ON d.id = t.district_assignment_id
			JOIN state_service_assignment s ON s.id = d.state_assignment_id
			WHERE s.service_id = ? AND v.village_id = ? AND s.status = 'ACTIVE' AND d.status = 'ACTIVE'
			  AND t.status = 'ACTIVE' AND v.status = 'ACTIVE'
			""";
	private final JdbcTemplate jdbc;

	/** @param jdbc Service Assignment persistence */
	public VillageAssignmentDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param service verified provider service
	 * @param maximum maximum number of assignments to fetch, including lookahead
	 * @param offset number of matches to skip
	 * @return Village assignments with parent-chain activity, ordered by Village UUID
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Placement> list(UUID service, int maximum, int offset) {
		return jdbc.query("""
				SELECT id, target_id, revision_id, status, ancestors_active
				FROM service_assignment_lifecycle WHERE service_id = ? AND level = 'village'
				ORDER BY target_id LIMIT ? OFFSET ?
				""", (row, index) -> new Placement(row.getObject("id", UUID.class), row.getObject("target_id", UUID.class),
				row.getObject("revision_id", UUID.class), row.getString("status"), row.getBoolean("ancestors_active")),
				service, maximum, offset);
	}

	/** @param id Village service assignment UUID
	 * @param villageId Village UUID
	 * @param revisionId pinned service revision UUID
	 * @param status Village assignment status
	 * @param ancestorsActive whether all parent assignments are active
	 */
	public record Placement(UUID id, UUID villageId, UUID revisionId, String status, boolean ancestorsActive) {}

	/** @param service requested service UUID
	 * @param village primary Village UUID
	 * @return active coverage after locking the State assignment root, or null if unavailable
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Coverage lockActiveCoverage(UUID service, UUID village) {
		boolean locked = Boolean.TRUE.equals(jdbc.query(ACTIVE_COVERAGE + " FOR SHARE OF s",
				rows -> { return rows.next(); }, service, village));
		if (!locked) {
			return null;
		}
		// Recheck descendant statuses after taking the same root lock used by assignment lifecycle changes.
		return jdbc.query(ACTIVE_COVERAGE, rows -> {
			return rows.next() ? new Coverage(rows.getObject("id", UUID.class), rows.getObject("revision_id", UUID.class)) : null;
		}, service, village);
	}

	/** @param assignmentId eligible Village assignment UUID
	 * @param revisionId pinned Catalog revision UUID
	 */
	public record Coverage(UUID assignmentId, UUID revisionId) {}

	/** @param parent locked active Taluka assignment for the same service and Taluka
	 * @param village eligible Village in the parent Taluka
	 * @param actor authenticated Taluka administrator
	 * @param correlationId request audit reference
	 * @return created Village assignment or null for a duplicate
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public VillageAssignment assign(TalukaAssignment parent, UUID village, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO village_service_assignment (id, taluka_assignment_id, taluka_id, village_id, status)
				VALUES (?, ?, ?, ?, 'ACTIVE')
				ON CONFLICT (taluka_assignment_id, village_id) DO NOTHING
				""", id, parent.id(), parent.talukaId(), village);
		if (inserted == 0) {
			return null;
		}
		jdbc.update("""
				INSERT INTO village_service_assignment_event (id, assignment_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, 'VILLAGE_SERVICE_ASSIGNED', ?)
				""", UUID.randomUUID(), id, actor, correlationId);
		return new VillageAssignment(id, parent.serviceId(), parent.revisionId(), parent.id(), parent.talukaId(),
				village, "ACTIVE");
	}

	/** @param id Village assignment identifier
	 * @param serviceId inherited service
	 * @param revisionId inherited approved revision
	 * @param talukaAssignmentId immediate parent assignment
	 * @param talukaId containing Taluka
	 * @param villageId target Village
	 * @param status current assignment status
	 */
	public record VillageAssignment(UUID id, UUID serviceId, UUID revisionId, UUID talukaAssignmentId,
			UUID talukaId, UUID villageId, String status) {}
}
