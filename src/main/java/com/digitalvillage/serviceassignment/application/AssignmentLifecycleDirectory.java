package com.digitalvillage.serviceassignment.application;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns assignment status updates, hierarchy queries and transition audit persistence. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class AssignmentLifecycleDirectory {
	private final JdbcTemplate jdbc;

	/** @param jdbc Service Assignment data access */
	public AssignmentLifecycleDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param level requested assignment level
	 * @param service requested service UUID
	 * @param id requested assignment UUID
	 * @return assignment and ancestry facts, or null if the assignment does not match
	 */
	public Assignment find(Level level, UUID service, UUID id) {
		return jdbc.query("""
				SELECT revision_id, root_id, scope_id, target_id, parent_id, status, ancestors_active
				FROM service_assignment_lifecycle WHERE level = ? AND service_id = ? AND id = ?
				""", rows -> {
			return rows.next() ? new Assignment(level, id, service, rows.getObject("revision_id", UUID.class),
					rows.getObject("root_id", UUID.class), rows.getObject("scope_id", UUID.class),
					rows.getObject("target_id", UUID.class), rows.getObject("parent_id", UUID.class),
					Status.valueOf(rows.getString("status")), rows.getBoolean("ancestors_active")) : null;
		}, level.route, service, id);
	}

	/** @param root State assignment UUID shared by this assignment branch
	 * @return whether the root exists and is locked against competing lifecycle changes and child creation
	 */
	public boolean lockRoot(UUID root) {
		return Boolean.TRUE.equals(jdbc.query("SELECT id FROM state_service_assignment WHERE id = ? FOR NO KEY UPDATE",
				rows -> { return rows.next(); }, root));
	}

	/** @param assignment assignment locked through its State root
	 * @param next requested resulting status
	 * @return descendants needing a change in parent-first order
	 */
	public List<Assignment> descendantsToChange(Assignment assignment, Status next) {
		String ancestryColumn = switch (assignment.level()) {
			case STATE -> "root_id";
			case DISTRICT -> "district_ancestor_id";
			case TALUKA -> "taluka_ancestor_id";
			case VILLAGE -> null;
		};
		if (ancestryColumn == null) {
			return List.of();
		}
		return jdbc.query("""
				SELECT level, id, scope_id, target_id, parent_id, status, ancestors_active
				FROM service_assignment_lifecycle
				WHERE %s = ? AND parent_id IS NOT NULL AND status <> ?
				ORDER BY CASE level WHEN 'district' THEN 1 WHEN 'taluka' THEN 2 ELSE 3 END, id
				""".formatted(ancestryColumn), (rows, index) -> new Assignment(Level.fromRoute(rows.getString("level")),
				rows.getObject("id", UUID.class), assignment.serviceId(), assignment.revisionId(), assignment.rootId(),
				rows.getObject("scope_id", UUID.class), rows.getObject("target_id", UUID.class),
				rows.getObject("parent_id", UUID.class), Status.valueOf(rows.getString("status")),
				rows.getBoolean("ancestors_active")), assignment.id(), next.name());
	}

	/** @param assignment selected assignment held stable by the root lock
	 * @return latest transition version, including version zero for a creation-only history
	 */
	public int currentVersion(Assignment assignment) {
		String events = assignment.level().route + "_service_assignment_event";
		return jdbc.queryForObject("SELECT COALESCE(MAX(transition_version), 0) FROM " + events + " WHERE assignment_id = ?",
				Integer.class, assignment.id());
	}

	/** @param assignment current assignment under the locked State root
	 * @param next new status
	 * @param actor authenticated executor
	 * @param reason validated reason for the change
	 * @param correlationId request audit reference
	 * @return monotonically increasing version of the committed transition for this assignment
	 */
	public int change(Assignment assignment, Status next, UUID actor, String reason, String correlationId) {
		Level level = assignment.level();
		String table = level.route + "_service_assignment";
		String events = table + "_event";
		String event = level.name() + "_SERVICE_ASSIGNMENT_" + (next == Status.ACTIVE ? "REACTIVATED" : "SUSPENDED");
		jdbc.update("UPDATE " + table + " SET status = ? WHERE id = ?", next.name(), assignment.id());
		return jdbc.queryForObject("""
				INSERT INTO %s (id, assignment_id, actor_account_id, event_type, correlation_id, transition_version,
				                reason, previous_status, resulting_status, target_id, parent_assignment_id)
				VALUES (?, ?, ?, ?, ?, (SELECT COALESCE(MAX(transition_version), 0) + 1 FROM %s WHERE assignment_id = ?),
				        ?, ?, ?, ?, ?)
				RETURNING transition_version
				""".formatted(events, events), Integer.class, UUID.randomUUID(), assignment.id(), actor, event,
				correlationId, assignment.id(), reason, assignment.status().name(), next.name(), assignment.targetId(),
				assignment.parentId());
	}

	/** Supported assignment levels and their exact API path values. */
	public enum Level {
		STATE("state"), DISTRICT("district"), TALUKA("taluka"), VILLAGE("village");

		private final String route;

		/** @param route API path value and internal table stem */
		Level(String route) {
			this.route = route;
		}

		/** @param route submitted path value
		 * @return matching assignment level, or null if unsupported
		 */
		public static Level fromRoute(String route) {
			for (Level level : values()) {
				if (level.route.equals(route)) {
					return level;
				}
			}
			return null;
		}
	}

	/** Statuses supported by the current assignment lifecycle. */
	public enum Status { ACTIVE, SUSPENDED }

	/** @param level assignment level
	 * @param id assignment UUID
	 * @param serviceId assigned service
	 * @param revisionId exact pinned revision
	 * @param rootId State assignment UUID for transaction locking
	 * @param scopeId required administrative anchor, null for State
	 * @param targetId assigned geography
	 * @param parentId immediate parent assignment, null for State
	 * @param status current assignment status
	 * @param ancestorsActive whether all ancestor assignments are active
	 */
	public record Assignment(Level level, UUID id, UUID serviceId, UUID revisionId, UUID rootId, UUID scopeId,
			UUID targetId, UUID parentId, Status status, boolean ancestorsActive) {}
}
