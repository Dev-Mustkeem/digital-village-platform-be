package com.digitalvillage.geography.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Kind;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Scope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads active geography records within explicit geography read grants. */
@Repository
public class GeographyReader {
	private final JdbcTemplate jdbc;

	/** @param jdbc geography store access */
	public GeographyReader(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param villageId requested village
	 * @param scopes verified read grants
	 * @return visible village, or empty for missing, inactive, and unauthorized records
	 */
	public Optional<Node> findVillage(UUID villageId, List<Scope> scopes) {
		Query query = authorized(Level.VILLAGE, scopes);
		query.parameters().add(villageId);
		return fetch(query, " AND v.id = ?").stream().findFirst();
	}

	/** @param level level of records to return
	 * @param scopes verified read grants
	 * @param limit maximum number of returned records
	 * @param offset number of visible records to skip
	 * @return stable ordered page of active and in-scope records
	 */
	public Page list(Level level, List<Scope> scopes, int limit, int offset) {
		Query query = authorized(level, scopes);
		query.parameters().add(limit + 1);
		query.parameters().add(offset);
		List<Node> matches = fetch(query, " ORDER BY " + level.alias + ".code, " + level.alias + ".id LIMIT ? OFFSET ?");
		boolean hasNext = matches.size() > limit;
		return new Page(List.copyOf(matches.subList(0, Math.min(limit, matches.size()))), limit, offset, hasNext);
	}

	/** @param level requested record level
	 * @param scopes verified read grants
	 * @return SQL and parameters for the authorized, active projection
	 */
	private Query authorized(Level level, List<Scope> scopes) {
		List<String> predicates = new ArrayList<>();
		List<Object> parameters = new ArrayList<>();
		for (Scope scope : scopes) {
			if (scope.kind() == Kind.GLOBAL) {
				predicates = List.of("TRUE");
				parameters.clear();
				break;
			}
			Level anchor = Level.valueOf(scope.kind().name());
			if (anchor.ordinal() <= level.ordinal()) {
				predicates.add(anchor.alias + ".id = ?");
				parameters.add(scope.anchorId());
			}
		}
		String alias = level.alias;
		String scopePredicate = predicates.isEmpty() ? "FALSE" : String.join(" OR ", predicates);
		return new Query("SELECT " + alias + ".id, " + alias + ".code, " + alias + ".name FROM " + level.activePath
				+ " AND (" + scopePredicate + ")", parameters);
	}

	/** @param query authorized select statement and its parameters
	 * @param suffix fixed detail or pagination clause
	 * @return matching geography projections
	 */
	private List<Node> fetch(Query query, String suffix) {
		return jdbc.query(query.sql() + suffix, (rows, index) ->
				new Node(rows.getObject("id", UUID.class), rows.getString("code"), rows.getString("name")),
				query.parameters().toArray());
	}

	/** Geography levels and their fixed active ancestry joins. */
	public enum Level {
		STATE("s", "state s WHERE s.active"),
		DISTRICT("d", "district d JOIN state s ON d.state_id = s.id WHERE d.active AND s.active"),
		TALUKA("t", """
				taluka t JOIN district d ON t.district_id = d.id JOIN state s ON d.state_id = s.id
				WHERE t.active AND d.active AND s.active
				"""),
		VILLAGE("v", """
				village v JOIN taluka t ON v.taluka_id = t.id JOIN district d ON t.district_id = d.id
				JOIN state s ON d.state_id = s.id WHERE v.active AND t.active AND d.active AND s.active
				""");

		private final String alias;
		private final String activePath;

		/** @param alias selected table alias
		 * @param activePath fixed hierarchy join and active filters
		 */
		Level(String alias, String activePath) {
			this.alias = alias;
			this.activePath = activePath;
		}
	}

	/** @param id geography identifier
	 * @param code geography code
	 * @param name geography name
	 */
	public record Node(UUID id, String code, String name) {}

	/** @param items visible records for the current page
	 * @param limit requested page size
	 * @param offset requested zero-based offset
	 * @param hasNext whether more visible records match
	 */
	public record Page(List<Node> items, int limit, int offset, boolean hasNext) {}

	/** @param sql authorized query
	 * @param parameters SQL bind values
	 */
	private record Query(String sql, List<Object> parameters) {}
}
