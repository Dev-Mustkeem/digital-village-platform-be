package com.digitalvillage.geography.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.digitalvillage.geography.infrastructure.GeographyReader.Level;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Locks active geography ancestry relevant to delegated administration. */
@Component
public class AdministratorDelegationTargets {
	private static final String ACTIVE_VILLAGE_PATH = """
			SELECT t.id FROM village v JOIN taluka t ON t.id = v.taluka_id
			JOIN district d ON d.id = t.district_id JOIN state s ON s.id = d.state_id
			WHERE v.id = :village AND v.active AND t.active AND d.active AND s.active
			""";
	private static final String LOCK_VILLAGE_PATH = " FOR SHARE OF v, t, d, s";
	private final NamedParameterJdbcTemplate jdbc;

	/** @param jdbc Geography store access */
	public AdministratorDelegationTargets(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param state State UUID
	 * @return active flag for the locked State, or null when missing
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Boolean lockStateActivity(UUID state) {
		return jdbc.query("SELECT active FROM state WHERE id = :state FOR SHARE",
				Map.of("state", state), rows -> {
					return rows.next() ? rows.getBoolean("active") : null;
				});
	}

	/** @param district District requested by the caller
	 * @param eligibleStates State anchors on matching grants
	 * @return locked active State UUID for an eligible active District or null
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID lockActiveDistrictParent(UUID district, List<UUID> eligibleStates) {
		if (eligibleStates.isEmpty()) {
			return null;
		}
		return jdbc.query("""
				SELECT s.id FROM district d JOIN state s ON s.id = d.state_id
				WHERE d.id = :district AND s.id IN (:states) AND d.active AND s.active
				FOR SHARE OF d, s
				""", Map.of("district", district, "states", eligibleStates), rows -> {
			return rows.next() ? rows.getObject("id", UUID.class) : null;
		});
	}

	/** @param taluka Taluka requested by the caller
	 * @param eligibleDistricts District anchors on matching grants
	 * @return locked active District UUID for an eligible active Taluka or null
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID lockActiveTalukaParent(UUID taluka, List<UUID> eligibleDistricts) {
		if (eligibleDistricts.isEmpty()) {
			return null;
		}
		return jdbc.query("""
				SELECT d.id FROM taluka t JOIN district d ON d.id = t.district_id JOIN state s ON s.id = d.state_id
				WHERE t.id = :taluka AND d.id IN (:districts) AND t.active AND d.active AND s.active
				FOR SHARE OF t, d, s
				""", Map.of("taluka", taluka, "districts", eligibleDistricts), rows -> {
			return rows.next() ? rows.getObject("id", UUID.class) : null;
		});
	}

	/**
	 * @param village Village requested by the caller
	 * @param eligibleTalukas Taluka anchors on matching grants
	 * @return locked active Taluka UUID for an eligible active Village or null
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID lockActiveVillageParent(UUID village, List<UUID> eligibleTalukas) {
		if (eligibleTalukas.isEmpty()) {
			return null;
		}
		return jdbc.query(ACTIVE_VILLAGE_PATH + " AND t.id IN (:talukas)" + LOCK_VILLAGE_PATH,
				Map.of("village", village, "talukas", eligibleTalukas), rows -> {
			return rows.next() ? rows.getObject("id", UUID.class) : null;
		});
	}

	/** @param village target Village UUID
	 * @return whether the Village and its ancestors are active and locked for this transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockActiveVillage(UUID village) {
		return Boolean.TRUE.equals(jdbc.query(ACTIVE_VILLAGE_PATH + LOCK_VILLAGE_PATH, Map.of("village", village),
				rows -> { return rows.next(); }));
	}

	/**
	 * @param level requested geography level, with State requiring a verified global caller
	 * @param target requested geography identifier
	 * @param eligibleParents verified parent scopes, empty for State creation under a global grant
	 * @return whether the active path matches; matching rows remain locked through the caller transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockActiveTarget(Level level, UUID target, List<UUID> eligibleParents) {
		return switch (level) {
			case STATE -> Boolean.TRUE.equals(lockStateActivity(target));
			case DISTRICT -> lockActiveDistrictParent(target, eligibleParents) != null;
			case TALUKA -> lockActiveTalukaParent(target, eligibleParents) != null;
			case VILLAGE -> lockActiveVillageParent(target, eligibleParents) != null;
		};
	}
}
