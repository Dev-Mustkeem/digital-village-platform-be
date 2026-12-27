package com.digitalvillage.citizen.application;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists citizen preferences and publication settings and queries the public service projection. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class CitizenDirectory {
	private static final String PUBLIC_SERVICES = """
			SELECT assignment_id, public_name, public_summary, booking_enabled, has_active_asset
			FROM citizen_visible_village_service WHERE village_id = ?
			""";
	private final JdbcTemplate jdbc;

	/** @param jdbc Citizen persistence */
	public CitizenDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param account new citizen's Identity account
	 * @param village selected Village preference
	 * @param fullName citizen's submitted display name
	 */
	public void createProfile(UUID account, UUID village, String fullName) {
		jdbc.update("INSERT INTO citizen_profile (account_id, selected_village_id, full_name) VALUES (?, ?, ?)",
				account, village, fullName);
	}

	/** @param account verified citizen actor
	 * @return profile details or null if the profile is missing
	 */
	public ProfileDetails profile(UUID account) {
		return jdbc.query("SELECT selected_village_id, full_name FROM citizen_profile WHERE account_id = ?", rows -> {
			return rows.next() ? new ProfileDetails(rows.getObject("selected_village_id", UUID.class), rows.getString("full_name"))
					: null;
		}, account);
	}

	/** @param account citizen completing their legacy registration
	 * @param fullName submitted display name
	 * @return existing Village preference after the successful change
	 */
	public UUID completeProfile(UUID account, String fullName) {
		return jdbc.queryForObject("UPDATE citizen_profile SET full_name = ? WHERE account_id = ? RETURNING selected_village_id",
				UUID.class, fullName, account);
	}

	/** @param account verified citizen actor
	 * @param village active Village preference
	 * @return whether the citizen profile exists
	 */
	public boolean selectVillage(UUID account, UUID village) {
		return jdbc.update("UPDATE citizen_profile SET selected_village_id = ? WHERE account_id = ?", village, account) == 1;
	}

	/** @param selectedVillageId citizen's current preference
	 * @param fullName display name, null for an incomplete legacy profile
	 */
	public record ProfileDetails(UUID selectedVillageId, String fullName) {}

	/** @param village selected public Village UUID
	 * @param maximum maximum number of services to fetch, including lookahead
	 * @param offset number of rows to skip
	 * @return explicitly published and currently visible services
	 */
	public List<VisibleService> services(UUID village, int maximum, int offset) {
		return jdbc.query(PUBLIC_SERVICES + " ORDER BY public_name, assignment_id LIMIT ? OFFSET ?",
				(row, index) -> new VisibleService(row.getObject("assignment_id", UUID.class), row.getString("public_name"),
						row.getString("public_summary"), row.getBoolean("booking_enabled"), row.getBoolean("has_active_asset")),
				village, maximum, offset);
	}

	/** @param village selected public Village UUID
	 * @param assignment requested booking option
	 * @return currently visible booking option or null
	 */
	public VisibleService service(UUID village, UUID assignment) {
		return jdbc.query(PUBLIC_SERVICES + " AND assignment_id = ?", row -> {
			return row.next() ? new VisibleService(row.getObject("assignment_id", UUID.class), row.getString("public_name"),
					row.getString("public_summary"), row.getBoolean("booking_enabled"), row.getBoolean("has_active_asset")) : null;
		}, village, assignment);
	}

	/** @param settings validated publication fields for a verified assignment
	 * @param actor authenticated publisher
	 * @param correlationId audit reference for the request
	 */
	public void saveSettings(Settings settings, UUID actor, String correlationId) {
		int changed = jdbc.update("""
				INSERT INTO citizen_service_settings (assignment_id, public_name, public_summary, published, booking_enabled)
				VALUES (?, ?, ?, ?, ?) ON CONFLICT (assignment_id) DO UPDATE
				SET public_name = EXCLUDED.public_name, public_summary = EXCLUDED.public_summary,
				    published = EXCLUDED.published, booking_enabled = EXCLUDED.booking_enabled
				WHERE (citizen_service_settings.public_name, citizen_service_settings.public_summary,
				       citizen_service_settings.published, citizen_service_settings.booking_enabled)
				   IS DISTINCT FROM (EXCLUDED.public_name, EXCLUDED.public_summary, EXCLUDED.published, EXCLUDED.booking_enabled)
				""", settings.assignmentId(), settings.publicName(), settings.publicSummary(), settings.published(),
				settings.bookingEnabled());
		if (changed == 1) {
			jdbc.update("""
					INSERT INTO citizen_service_settings_event
					    (id, assignment_id, actor_account_id, public_name, public_summary, published, booking_enabled, correlation_id)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?)
					""", UUID.randomUUID(), settings.assignmentId(), actor, settings.publicName(), settings.publicSummary(),
					settings.published(), settings.bookingEnabled(), correlationId);
		}
	}

	/** @param assignmentId selectable public assignment UUID
	 * @param name display name supplied by the publisher
	 * @param summary optional public description
	 * @param bookingEnabled explicit booking configuration
	 * @param activeAsset whether the service has an active registered asset in this Village
	 */
	public record VisibleService(UUID assignmentId, String name, String summary, boolean bookingEnabled, boolean activeAsset) {}

	/** @param assignmentId verified Village assignment
	 * @param publicName approved public display name
	 * @param publicSummary approved optional public description
	 * @param published whether to expose the service
	 * @param bookingEnabled whether this publication allows booking prechecks
	 */
	public record Settings(UUID assignmentId, String publicName, String publicSummary, boolean published, boolean bookingEnabled) {}
}
