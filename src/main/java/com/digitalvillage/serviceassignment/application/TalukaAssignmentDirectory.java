package com.digitalvillage.serviceassignment.application;

import java.util.UUID;

import com.digitalvillage.serviceassignment.application.DistrictAssignmentDirectory.DistrictAssignment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists Taluka assignments and their audit events. */
@Repository
public class TalukaAssignmentDirectory {
	private final JdbcTemplate jdbc;

	/** @param jdbc Service Assignment persistence */
	public TalukaAssignmentDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param service requested service UUID
	 * @param taluka Taluka that contains the eligible Village
	 * @return active Taluka assignment with active District and State ancestors, or null when unavailable
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public TalukaAssignment lockActiveParent(UUID service, UUID taluka) {
		return jdbc.query("""
				SELECT t.id, s.revision_id, t.district_assignment_id, t.district_id
				FROM taluka_service_assignment t
				JOIN district_service_assignment d ON d.id = t.district_assignment_id AND d.district_id = t.district_id
				JOIN state_service_assignment s ON s.id = d.state_assignment_id AND s.state_id = d.state_id
				WHERE s.service_id = ? AND t.taluka_id = ?
				  AND t.status = 'ACTIVE' AND d.status = 'ACTIVE' AND s.status = 'ACTIVE'
				FOR SHARE OF t, d, s
				""", rows -> {
			return rows.next() ? new TalukaAssignment(rows.getObject("id", UUID.class), service,
					rows.getObject("revision_id", UUID.class), rows.getObject("district_assignment_id", UUID.class),
					rows.getObject("district_id", UUID.class), taluka, "ACTIVE") : null;
		}, service, taluka);
	}

	/** @param parent locked active District assignment for the same service and District
	 * @param taluka eligible Taluka in the parent District
	 * @param actor authenticated District administrator
	 * @param correlationId request audit reference
	 * @return created Taluka assignment or null for a duplicate
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public TalukaAssignment assign(DistrictAssignment parent, UUID taluka, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO taluka_service_assignment (id, district_assignment_id, district_id, taluka_id, status)
				VALUES (?, ?, ?, ?, 'ACTIVE')
				ON CONFLICT (district_assignment_id, taluka_id) DO NOTHING
				""", id, parent.id(), parent.districtId(), taluka);
		if (inserted == 0) {
			return null;
		}
		jdbc.update("""
				INSERT INTO taluka_service_assignment_event (id, assignment_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, 'TALUKA_SERVICE_ASSIGNED', ?)
				""", UUID.randomUUID(), id, actor, correlationId);
		return new TalukaAssignment(id, parent.serviceId(), parent.revisionId(), parent.id(), parent.districtId(),
				taluka, "ACTIVE");
	}

	/** @param id Taluka assignment identifier
	 * @param serviceId inherited service
	 * @param revisionId inherited approved revision
	 * @param districtAssignmentId immediate parent assignment
	 * @param districtId containing District
	 * @param talukaId target Taluka
	 * @param status current assignment status
	 */
	public record TalukaAssignment(UUID id, UUID serviceId, UUID revisionId, UUID districtAssignmentId,
			UUID districtId, UUID talukaId, String status) {}
}
