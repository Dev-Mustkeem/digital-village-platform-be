package com.digitalvillage.geography.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolves Village metadata for provider assignments and public discovery. */
@Repository
public class AssignedVillageDirectory {
	private final NamedParameterJdbcTemplate jdbc;

	/** @param jdbc Geography persistence */
	public AssignedVillageDirectory(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param ids Village UUIDs verified through the caller's service assignments
	 * @return Village metadata, including inactive geography paths
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Village> find(List<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.query("""
				SELECT v.id, v.code, v.name, v.active AND t.active AND d.active AND s.active AS path_active
				FROM village v JOIN taluka t ON t.id = v.taluka_id
				JOIN district d ON d.id = t.district_id JOIN state s ON s.id = d.state_id
				WHERE v.id IN (:ids)
				""", Map.of("ids", ids), (row, index) -> new Village(row.getObject("id", UUID.class),
				row.getString("code"), row.getString("name"), row.getBoolean("path_active")));
	}

	/** @param search normalized search fragment, or an empty string
	 * @param maximum maximum number of results, including lookahead
	 * @param offset number of matches to skip
	 * @return public identifiers and names within active geography
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<PublicVillage> publicVillages(String search, int maximum, int offset) {
		return jdbc.query("""
				SELECT v.id, v.code, v.name, t.name AS taluka_name, d.name AS district_name, s.name AS state_name
				FROM village v JOIN taluka t ON t.id = v.taluka_id
				JOIN district d ON d.id = t.district_id JOIN state s ON s.id = d.state_id
				WHERE v.active AND t.active AND d.active AND s.active
				  AND (:search = '' OR strpos(lower(v.name), lower(:search)) > 0
				         OR strpos(lower(v.code), lower(:search)) > 0 OR strpos(lower(d.name), lower(:search)) > 0)
				ORDER BY v.name, s.name, d.name, t.name, v.id LIMIT :maximum OFFSET :offset
				""", Map.of("search", search, "maximum", maximum, "offset", offset),
				(row, index) -> new PublicVillage(row.getObject("id", UUID.class), row.getString("code"), row.getString("name"),
						row.getString("taluka_name"), row.getString("district_name"), row.getString("state_name")));
	}

	/** @param id public Village identifier
	 * @param code Village code
	 * @param name Village name
	 * @param talukaName containing Taluka
	 * @param districtName containing District
	 * @param stateName containing State
	 */
	public record PublicVillage(UUID id, String code, String name, String talukaName, String districtName, String stateName) {}

	/** @param id Village UUID
	 * @param code Village code
	 * @param name Village display name
	 * @param pathActive whether the Village and all geography ancestors are active
	 */
	public record Village(UUID id, String code, String name, boolean pathActive) {}
}
