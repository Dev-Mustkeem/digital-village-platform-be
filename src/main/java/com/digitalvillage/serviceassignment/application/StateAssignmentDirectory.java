package com.digitalvillage.serviceassignment.application;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists State assignments and their audit events. */
@Repository
public class StateAssignmentDirectory {
	private final JdbcTemplate jdbc;

	/** @param jdbc Service Assignment persistence */
	public StateAssignmentDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param service service to assign
	 * @param revision approved revision belonging to that service
	 * @param state active target State
	 * @param actor authenticated global administrator
	 * @param correlationId request audit reference
	 * @return active assignment or null if the service is already assigned to the State
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Assignment assign(UUID service, UUID revision, UUID state, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO state_service_assignment (id, service_id, revision_id, state_id, status)
				VALUES (?, ?, ?, ?, 'ACTIVE') ON CONFLICT (service_id, state_id) DO NOTHING
				""", id, service, revision, state);
		if (inserted == 0) {
			return null;
		}
		jdbc.update("""
				INSERT INTO state_service_assignment_event (id, assignment_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, 'STATE_SERVICE_ASSIGNED', ?)
				""", UUID.randomUUID(), id, actor, correlationId);
		return new Assignment(id, service, revision, state, "ACTIVE");
	}

	/** @param service service that the child assignment will expose
	 * @param state State that contains the target District
	 * @return active State assignment locked through the transaction or null
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Assignment lockActiveParent(UUID service, UUID state) {
		return jdbc.query("""
				SELECT id, revision_id FROM state_service_assignment
				WHERE service_id = ? AND state_id = ? AND status = 'ACTIVE' FOR SHARE
				""", rows -> {
			return rows.next() ? new Assignment(rows.getObject("id", UUID.class), service,
					rows.getObject("revision_id", UUID.class), state, "ACTIVE") : null;
		}, service, state);
	}

	/** @param id State assignment identifier
	 * @param serviceId assigned service
	 * @param revisionId pinned approved revision
	 * @param stateId target State
	 * @param status current assignment status
	 */
	public record Assignment(UUID id, UUID serviceId, UUID revisionId, UUID stateId, String status) {}
}
