package com.digitalvillage.geography.application;

import java.util.UUID;

import com.digitalvillage.geography.infrastructure.GeographyReader.Level;
import com.digitalvillage.geography.infrastructure.GeographyReader.Node;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates geography nodes and their audit records as an atomic operation. */
@Service
public class GeographyCreation {
	private final JdbcTemplate jdbc;

	/** @param jdbc Geography persistence */
	public GeographyCreation(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * @param level node level to create
	 * @param parent immediate parent ID, or null for State
	 * @param code normalized geography code
	 * @param name normalized geography name
	 * @param actor authenticated actor account ID
	 * @param correlationId request correlation identifier
	 * @return successful node or a rule failure
	 */
	@Transactional
	@PreAuthorize("hasAuthority('geography.create')")
	public Result create(Level level, UUID parent, String code, String name, UUID actor, String correlationId) {
		if (level != Level.STATE) {
			Boolean active = parentIsActive(level, parent);
			if (active == null) {
				return new Result(Outcome.PARENT_MISSING, null);
			}
			if (!active) {
				return new Result(Outcome.PARENT_INACTIVE, null);
			}
		}
		UUID id = UUID.randomUUID();
		if (insert(level, parent, code, name, id) == 0) {
			return new Result(Outcome.DUPLICATE_CODE, null);
		}
		jdbc.update("""
				INSERT INTO geography_creation_audit
				    (id, actor_account_id, action, target_level, target_id, parent_id, outcome, correlation_id)
				VALUES (?, ?, 'GEOGRAPHY_CREATED', ?, ?, ?, 'SUCCESS', ?)
				""", UUID.randomUUID(), actor, level.name(), id, parent, correlationId);
		return new Result(Outcome.CREATED, new Node(id, code, name));
	}

	/**
	 * @param level requested child level
	 * @param parent immediate parent identifier
	 * @return active ancestry status, or null when the parent cannot be found
	 * @throws IllegalArgumentException if no parent is required for this level
	 */
	private Boolean parentIsActive(Level level, UUID parent) {
		String sql = switch (level) {
			case DISTRICT -> "SELECT s.active FROM state s WHERE s.id = ? FOR SHARE OF s";
			case TALUKA -> """
					SELECT d.active AND s.active FROM district d JOIN state s ON s.id = d.state_id
					WHERE d.id = ? FOR SHARE OF d, s
					""";
			case VILLAGE -> """
					SELECT t.active AND d.active AND s.active FROM taluka t
					JOIN district d ON d.id = t.district_id JOIN state s ON s.id = d.state_id
					WHERE t.id = ? FOR SHARE OF t, d, s
					""";
			case STATE -> throw new IllegalArgumentException("State has no parent");
		};
		return jdbc.query(sql, rows -> rows.next() ? rows.getBoolean(1) : null, parent);
	}

	/**
	 * @param level node level
	 * @param parent parent identifier when applicable
	 * @param code normalized code
	 * @param name normalized name
	 * @param id new node identifier
	 * @return inserted row count
	 */
	private int insert(Level level, UUID parent, String code, String name, UUID id) {
		return switch (level) {
			case STATE -> jdbc.update("""
					INSERT INTO state (id, code, name, active) VALUES (?, ?, ?, true)
					ON CONFLICT (upper(code)) DO NOTHING
					""", id, code, name);
			case DISTRICT -> jdbc.update("""
					INSERT INTO district (id, state_id, code, name, active) VALUES (?, ?, ?, ?, true)
					ON CONFLICT (state_id, upper(code)) DO NOTHING
					""", id, parent, code, name);
			case TALUKA -> jdbc.update("""
					INSERT INTO taluka (id, district_id, code, name, active) VALUES (?, ?, ?, ?, true)
					ON CONFLICT (district_id, upper(code)) DO NOTHING
					""", id, parent, code, name);
			case VILLAGE -> jdbc.update("""
					INSERT INTO village (id, taluka_id, code, name, active) VALUES (?, ?, ?, ?, true)
					ON CONFLICT (taluka_id, upper(code)) DO NOTHING
					""", id, parent, code, name);
		};
	}

	/** Outcome of Geography creation. */
	public enum Outcome { CREATED, PARENT_MISSING, PARENT_INACTIVE, DUPLICATE_CODE }

	/** @param outcome rule result
	 * @param node committed node on success
	 */
	public record Result(Outcome outcome, Node node) {}
}
