package com.digitalvillage.servicecatalog.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists service identities, initial revisions, and Catalog audit events. */
@Repository
public class CatalogDirectory {
	private static final String PROVIDER_REVISIONS = """
			SELECT s.id, s.provider_id, s.code, r.id AS revision_id, r.revision_number, r.name, r.description, r.status
			FROM catalog_service s JOIN service_revision r ON r.service_id = s.id
			WHERE s.provider_id = ? AND r.revision_number = 1
			""";
	private static final String REVISION_QUERY = PROVIDER_REVISIONS + " AND s.id = ?";
	private final JdbcTemplate jdbc;

	/** @param jdbc Catalog persistence */
	public CatalogDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param provider verified provider scope
	 * @param maximum maximum number of records to fetch, including lookahead
	 * @param offset number of records to skip
	 * @return service revisions in service code order
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Revision> list(UUID provider, int maximum, int offset) {
		return jdbc.query(PROVIDER_REVISIONS + " ORDER BY s.code LIMIT ? OFFSET ?", (row, index) -> revision(row),
				provider, maximum, offset);
	}

	/** @param provider active provider ID
	 * @param code normalized provider-local service code
	 * @param name revision display name
	 * @param description optional revision description
	 * @param actor authenticated creator
	 * @param correlationId request audit reference
	 * @return persisted draft or null for a duplicate code
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Revision draft(UUID provider, String code, String name, String description, UUID actor, String correlationId) {
		UUID service = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO catalog_service (id, provider_id, code) VALUES (?, ?, ?)
				ON CONFLICT (provider_id, code) DO NOTHING
				""", service, provider, code);
		if (inserted == 0) {
			return null;
		}
		UUID revision = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO service_revision (id, service_id, revision_number, name, description, status)
				VALUES (?, ?, 1, ?, ?, 'DRAFT')
				""", revision, service, name, description);
		audit(revision, actor, "SERVICE_DRAFT_CREATED", Status.DRAFT, correlationId);
		return new Revision(service, provider, code, revision, 1, name, description, Status.DRAFT);
	}

	/** @param provider active provider identified by the route
	 * @param service service UUID under that provider
	 * @param transition allowed Catalog transition
	 * @param actor authenticated executor
	 * @param correlationId request audit reference
	 * @return updated revision or safe failure outcome
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public TransitionResult transition(UUID provider, UUID service, Transition transition, UUID actor, String correlationId) {
		Revision current = jdbc.query(REVISION_QUERY + " FOR UPDATE OF r", rows -> {
			return rows.next() ? revision(rows) : null;
		}, provider, service);
		if (current == null) {
			return new TransitionResult(TransitionOutcome.NOT_FOUND, null);
		}
		if (current.status() != transition.required) {
			return new TransitionResult(TransitionOutcome.STATE_CONFLICT, null);
		}
		jdbc.update("UPDATE service_revision SET status = ? WHERE id = ?", transition.next.name(), current.revisionId());
		audit(current.revisionId(), actor, transition.event, transition.next, correlationId);
		return new TransitionResult(TransitionOutcome.OK, new Revision(current.id(), current.providerId(), current.code(),
				current.revisionId(), current.revisionNumber(), current.name(), current.description(), transition.next));
	}

	/** @param provider owning provider ID
	 * @param service service UUID
	 * @return current revision held stable for the caller transaction, or null for a missing service
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Revision lockCurrentRevision(UUID provider, UUID service) {
		return jdbc.query(REVISION_QUERY + " FOR SHARE OF r", rows -> {
			return rows.next() ? revision(rows) : null;
		}, provider, service);
	}

	/** @param provider owning provider ID
	 * @param service requested service ID
	 * @return whether the service belongs to the provider and was locked in this transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockService(UUID provider, UUID service) {
		return Boolean.TRUE.equals(jdbc.query("""
				SELECT id FROM catalog_service WHERE provider_id = ? AND id = ? FOR SHARE
				""", rows -> {
			return rows.next();
		}, provider, service));
	}

	/** @param provider provider identifier from the credential
	 * @param service service identifier from the credential
	 * @param code service code from the integration route
	 * @return whether the route names the credential's service
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockServiceCode(UUID provider, UUID service, String code) {
		return Boolean.TRUE.equals(jdbc.query("""
				SELECT id FROM catalog_service WHERE provider_id = ? AND id = ? AND code = ? FOR SHARE
				""", rows -> { return rows.next(); }, provider, service, code));
	}

	/** @param service requested service UUID
	 * @param revision exact revision pinned by the assignment
	 * @return whether the pinned revision is approved and held stable through this transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockApprovedRevision(UUID service, UUID revision) {
		return Boolean.TRUE.equals(jdbc.query("""
				SELECT id FROM service_revision WHERE service_id = ? AND id = ? AND status = 'APPROVED' FOR SHARE
				""", rows -> { return rows.next(); }, service, revision));
	}

	/** @param rows current projection row
	 * @return service revision projection
	 * @throws SQLException if a projection column cannot be read
	 */
	private Revision revision(ResultSet rows) throws SQLException {
		return new Revision(rows.getObject("id", UUID.class), rows.getObject("provider_id", UUID.class),
				rows.getString("code"), rows.getObject("revision_id", UUID.class), rows.getInt("revision_number"),
				rows.getString("name"), rows.getString("description"), Status.valueOf(rows.getString("status")));
	}

	/** @param revision affected revision
	 * @param actor authenticated actor
	 * @param event Catalog audit event code
	 * @param status committed revision state
	 * @param correlationId request audit reference
	 */
	private void audit(UUID revision, UUID actor, String event, Status status, String correlationId) {
		jdbc.update("""
				INSERT INTO service_catalog_audit_event
				    (id, revision_id, actor_account_id, event_type, resulting_status, correlation_id)
				VALUES (?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), revision, actor, event, status.name(), correlationId);
	}

	/** Initial Catalog workflow states. */
	public enum Status { DRAFT, SUBMITTED, APPROVED }

	/** Approved workflow transitions and their audit codes. */
	public enum Transition {
		SUBMIT(Status.DRAFT, Status.SUBMITTED, "SERVICE_SUBMITTED"),
		APPROVE(Status.SUBMITTED, Status.APPROVED, "SERVICE_APPROVED");

		private final Status required;
		private final Status next;
		private final String event;

		/** @param required source state
		 * @param next resulting state
		 * @param event associated success audit code
		 */
		Transition(Status required, Status next, String event) {
			this.required = required;
			this.next = next;
			this.event = event;
		}
	}

	/** Domain outcomes for a revision transition. */
	public enum TransitionOutcome { OK, NOT_FOUND, STATE_CONFLICT }

	/** @param outcome transition outcome
	 * @param revision revision returned on success
	 */
	public record TransitionResult(TransitionOutcome outcome, Revision revision) {}

	/** @param id stable service ID
	 * @param providerId owning provider UUID
	 * @param code provider-local service code
	 * @param revisionId first revision UUID
	 * @param revisionNumber revision sequence number
	 * @param name revision display name
	 * @param description optional revision description
	 * @param status current revision workflow state
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Revision(UUID id, UUID providerId, String code, UUID revisionId, int revisionNumber, String name,
			String description, Status status) {}
}
