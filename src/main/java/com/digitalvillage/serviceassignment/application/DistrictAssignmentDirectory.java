package com.digitalvillage.serviceassignment.application;

import java.util.UUID;

import com.digitalvillage.serviceassignment.application.StateAssignmentDirectory.Assignment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists District assignments and their audit events. */
@Repository
public class DistrictAssignmentDirectory {
	private final JdbcTemplate jdbc;

	/** @param jdbc Service Assignment persistence */
	public DistrictAssignmentDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param service requested service UUID
	 * @param district District that contains the eligible Taluka
	 * @return active District assignment with an active State parent, or null when unavailable
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public DistrictAssignment lockActiveParent(UUID service, UUID district) {
		return jdbc.query("""
				SELECT d.id, s.revision_id, d.state_assignment_id, d.state_id, d.status
				FROM district_service_assignment d
				JOIN state_service_assignment s ON s.id = d.state_assignment_id AND s.state_id = d.state_id
				WHERE s.service_id = ? AND d.district_id = ? AND d.status = 'ACTIVE' AND s.status = 'ACTIVE'
				FOR SHARE OF d, s
				""", rows -> {
			return rows.next() ? new DistrictAssignment(rows.getObject("id", UUID.class), service,
					rows.getObject("revision_id", UUID.class), rows.getObject("state_assignment_id", UUID.class),
					rows.getObject("state_id", UUID.class), district, rows.getString("status")) : null;
		}, service, district);
	}

	/** @param parent locked active State assignment for the same service and State
	 * @param district eligible District in the parent State
	 * @param actor authenticated State administrator
	 * @param correlationId request audit reference
	 * @return created District assignment or null for a duplicate
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public DistrictAssignment assign(Assignment parent, UUID district, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO district_service_assignment (id, state_assignment_id, state_id, district_id, status)
				VALUES (?, ?, ?, ?, 'ACTIVE')
				ON CONFLICT (state_assignment_id, district_id) DO NOTHING
				""", id, parent.id(), parent.stateId(), district);
		if (inserted == 0) {
			return null;
		}
		jdbc.update("""
				INSERT INTO district_service_assignment_event (id, assignment_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, 'DISTRICT_SERVICE_ASSIGNED', ?)
				""", UUID.randomUUID(), id, actor, correlationId);
		return new DistrictAssignment(id, parent.serviceId(), parent.revisionId(), parent.id(), parent.stateId(),
				district, "ACTIVE");
	}

	/** @param id District assignment identifier
	 * @param serviceId inherited service
	 * @param revisionId inherited approved revision
	 * @param stateAssignmentId immediate parent assignment
	 * @param stateId containing State
	 * @param districtId target District
	 * @param status current assignment status
	 */
	public record DistrictAssignment(UUID id, UUID serviceId, UUID revisionId, UUID stateAssignmentId, UUID stateId,
			UUID districtId, String status) {}
}
