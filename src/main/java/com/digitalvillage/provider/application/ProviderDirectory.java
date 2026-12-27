package com.digitalvillage.provider.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns Provider profile persistence, lifecycle transitions, and audit records. */
@Repository
public class ProviderDirectory {
	private static final String SELECT_PROFILE = """
			SELECT id, legal_name, registration_authority, registration_number, contact_name,
			       contact_email, contact_phone, owner_email, status
			FROM provider WHERE id = ?
			""";

	private final JdbcTemplate jdbc;

	/** @param jdbc Provider persistence */
	public ProviderDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * @param input normalized legal registration and contacts
	 * @param actor onboarding administrator
	 * @param correlationId request identifier
	 * @return pending profile or null on duplicate registration
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Profile onboard(Registration input, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO provider (id, legal_name, registration_authority, registration_number, contact_name,
				                      contact_email, contact_phone, owner_email, status)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING_VERIFICATION')
				ON CONFLICT (registration_authority, registration_number) DO NOTHING
				""", id, input.legalName(), input.registrationAuthority(), input.registrationNumber(), input.contactName(),
				input.contactEmail(), input.contactPhone(), input.ownerEmail());
		if (inserted == 0) {
			return null;
		}
		audit(id, "PROVIDER_ONBOARDED", actor, null, correlationId);
		return new Profile(id, input.legalName(), input.registrationAuthority(), input.registrationNumber(),
				input.contactName(), input.contactEmail(), input.contactPhone(), input.ownerEmail(), Status.PENDING_VERIFICATION);
	}

	/** @param id provider identifier
	 * @return locked profile or null if absent
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Profile lock(UUID id) {
		return jdbc.query(SELECT_PROFILE + " FOR UPDATE", rows -> {
			return rows.next() ? profile(rows) : null;
		}, id);
	}

	/** @param id provider whose active state is required
	 * @return whether the active provider exists and is locked for a dependent operation
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockActive(UUID id) {
		return Boolean.TRUE.equals(jdbc.query("""
				SELECT id FROM provider WHERE id = ? AND status = 'ACTIVE' FOR SHARE
				""", rows -> {
			return rows.next();
		}, id));
	}

	/** @param id provider identifier
	 * @param includePending whether administrative visibility includes pending profiles
	 * @return visible matching profile or null
	 */
	public Profile find(UUID id, boolean includePending) {
		return jdbc.query(SELECT_PROFILE + " AND (? OR status = 'ACTIVE')", rows -> {
			return rows.next() ? profile(rows) : null;
		}, id, includePending);
	}

	/** @param id locked provider identifier
	 * @param actor verifying administrator
	 * @param owner new owner account
	 * @param correlationId request identifier
	 * @throws IllegalStateException if the expected pending row cannot be transitioned
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void activate(UUID id, UUID actor, UUID owner, String correlationId) {
		int updated = jdbc.update("""
				UPDATE provider SET status = 'ACTIVE', activated_at = statement_timestamp(), activated_by = ?
				WHERE id = ? AND status = 'PENDING_VERIFICATION'
				""", actor, id);
		if (updated != 1) {
			throw new IllegalStateException("Provider activation requires a pending provider");
		}
		audit(id, "PROVIDER_ACTIVATED", actor, owner, correlationId);
	}

	/** @param provider provider identifier
	 * @param event lifecycle event
	 * @param actor initiating administrator
	 * @param owner committed owner account, if applicable
	 * @param correlationId request identifier
	 */
	private void audit(UUID provider, String event, UUID actor, UUID owner, String correlationId) {
		jdbc.update("""
				INSERT INTO provider_audit_event (id, provider_id, event_type, actor_account_id, owner_account_id, correlation_id)
				VALUES (?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), provider, event, actor, owner, correlationId);
	}

	/** @param row current database row
	 * @return projected provider profile
	 * @throws SQLException if a column cannot be read
	 */
	private Profile profile(ResultSet row) throws SQLException {
		return new Profile(row.getObject("id", UUID.class), row.getString("legal_name"),
				row.getString("registration_authority"), row.getString("registration_number"),
				row.getString("contact_name"), row.getString("contact_email"), row.getString("contact_phone"),
				row.getString("owner_email"), Status.valueOf(row.getString("status")));
	}

	/** Implemented provider lifecycle states. */
	public enum Status { PENDING_VERIFICATION, ACTIVE }

	/** @param legalName registered organization name
	 * @param registrationAuthority issuing register code
	 * @param registrationNumber registration identifier
	 * @param contactName operational contact name
	 * @param contactEmail operational contact email
	 * @param contactPhone optional international contact phone
	 * @param ownerEmail separately nominated owner login
	 */
	public record Registration(String legalName, String registrationAuthority, String registrationNumber, String contactName,
			String contactEmail, String contactPhone, String ownerEmail) {}

	/** @param id stable provider identifier
	 * @param legalName registered organization name
	 * @param registrationAuthority issuing register code
	 * @param registrationNumber registration identifier
	 * @param contactName operational contact name
	 * @param contactEmail operational contact email
	 * @param contactPhone optional international contact phone
	 * @param ownerEmail nominated owner email
	 * @param status lifecycle state
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	public record Profile(UUID id, String legalName, String registrationAuthority, String registrationNumber,
			String contactName, String contactEmail, String contactPhone, String ownerEmail, Status status) {}
}
