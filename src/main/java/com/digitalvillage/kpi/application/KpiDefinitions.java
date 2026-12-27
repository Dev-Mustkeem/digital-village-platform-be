package com.digitalvillage.kpi.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Owns stable KPI identities, immutable versions, and their audit records. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class KpiDefinitions {
	private static final String VERSION_COLUMNS = "id, version_number, schema_content, status, effective_from";
	private final JdbcTemplate jdbc;
	private final ObjectMapper json;

	/** @param jdbc KPI persistence
	 * @param json schema serialization
	 */
	public KpiDefinitions(JdbcTemplate jdbc, ObjectMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** @param service owning service
	 * @param code normalized service-local code
	 * @return created definition or null when the code already exists
	 */
	public Definition create(UUID service, String code) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO kpi_definition (id, service_id, code) VALUES (?, ?, ?)
				ON CONFLICT (service_id, code) DO NOTHING
				""", id, service, code);
		return inserted == 0 ? null : new Definition(id, service, code, null);
	}

	/** @param service owning service
	 * @param id requested definition
	 * @param write whether to lock this definition against competing version writes
	 * @return definition in this service or null
	 */
	public Definition find(UUID service, UUID id, boolean write) {
		String sql = "SELECT code FROM kpi_definition WHERE service_id = ? AND id = ?" + (write ? " FOR UPDATE" : "");
		return jdbc.query(sql, rows -> {
			return rows.next() ? new Definition(id, service, rows.getString("code"), null) : null;
		}, service, id);
	}

	/** @param definition locked or newly created definition
	 * @param schema validated version content
	 * @param actor authenticated owner
	 * @param correlationId request audit reference
	 * @return new draft with the next version number
	 */
	public Version draft(Definition definition, KpiSchema schema, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int version = jdbc.queryForObject("""
				INSERT INTO kpi_definition_version (id, definition_id, version_number, schema_content, status)
				VALUES (?, ?, (SELECT COALESCE(MAX(version_number), 0) + 1 FROM kpi_definition_version
				              WHERE definition_id = ?), CAST(? AS jsonb), 'DRAFT')
				RETURNING version_number
				""", Integer.class, id, definition.id(), definition.id(), json.writeValueAsString(schema));
		audit(id, actor, "KPI_VERSION_DRAFTED", correlationId);
		return new Version(id, definition.id(), definition.code(), version, Status.DRAFT, null, schema);
	}

	/** @param definition locked definition for this service
	 * @param version target version number
	 * @param approval whether this action approves a submitted version
	 * @param requestedEffective optional future effective time
	 * @param actor authenticated executor
	 * @param correlationId request audit reference
	 * @return version or safe lifecycle failure
	 */
	public Transition transition(Definition definition, int version, boolean approval, Instant requestedEffective,
			UUID actor, String correlationId) {
		Version current = jdbc.query("SELECT " + VERSION_COLUMNS
				+ " FROM kpi_definition_version WHERE definition_id = ? AND version_number = ?", rows -> {
			return rows.next() ? readVersion(definition, rows) : null;
		}, definition.id(), version);
		if (current == null) {
			return new Transition(TransitionOutcome.NOT_FOUND, null);
		}
		if (current.status() != (approval ? Status.SUBMITTED : Status.DRAFT)) {
			return new Transition(TransitionOutcome.STATE_CONFLICT, null);
		}
		Instant effective = null;
		if (approval) {
			Instant now = jdbc.queryForObject("SELECT statement_timestamp()", OffsetDateTime.class).toInstant();
			effective = requestedEffective == null ? now : requestedEffective.truncatedTo(ChronoUnit.MICROS);
			if (effective.isBefore(now) || !followsApprovedVersions(definition.id(), version, effective)) {
				return new Transition(TransitionOutcome.EFFECTIVE_CONFLICT, null);
			}
			var aggregation = current.schema().aggregation();
			if (aggregation.method() == KpiSchema.Method.RATIO && !hasNumericRatioInputs(definition.serviceId(), effective,
					aggregation.numeratorCode(), aggregation.denominatorCode())) {
				return new Transition(TransitionOutcome.RATIO_INPUTS_REQUIRED, null);
			}
		}
		Status next = approval ? Status.APPROVED : Status.SUBMITTED;
		jdbc.update("UPDATE kpi_definition_version SET status = ?, effective_from = ? WHERE id = ?", next.name(),
				effective == null ? null : effective.atOffset(ZoneOffset.UTC), current.id());
		audit(current.id(), actor, approval ? "KPI_VERSION_APPROVED" : "KPI_VERSION_SUBMITTED", correlationId);
		return new Transition(TransitionOutcome.OK, new Version(current.id(), definition.id(), definition.code(), version,
				next, effective, current.schema()));
	}

	/** @param service owning service
	 * @param limit maximum number of definitions
	 * @param offset number of definitions to skip
	 * @return page of definitions with the version effective at query time, if any
	 */
	public Page<Definition> list(UUID service, int limit, int offset) {
		var rows = jdbc.query("""
				SELECT d.id, d.code, effective.version_number
				FROM kpi_definition d LEFT JOIN LATERAL (
				    SELECT version_number FROM kpi_definition_version v
				    WHERE v.definition_id = d.id AND v.status = 'APPROVED' AND v.effective_from <= statement_timestamp()
				    ORDER BY v.effective_from DESC LIMIT 1
				) effective ON true
				WHERE d.service_id = ? ORDER BY d.code LIMIT ? OFFSET ?
				""", (row, index) -> new Definition(row.getObject("id", UUID.class), service, row.getString("code"),
				row.getObject("version_number", Integer.class)), service, limit + 1, offset);
		return page(rows, limit, offset);
	}

	/** @param definition requested definition in the owning service
	 * @param limit maximum number of versions
	 * @param offset number of versions to skip
	 * @return page of version history in descending version order
	 */
	public Page<Version> versions(Definition definition, int limit, int offset) {
		var rows = jdbc.query("SELECT " + VERSION_COLUMNS
				+ " FROM kpi_definition_version WHERE definition_id = ? ORDER BY version_number DESC LIMIT ? OFFSET ?",
				(row, index) -> readVersion(definition, row), definition.id(), limit + 1, offset);
		return page(rows, limit, offset);
	}

	/** @param service service from the integration credential
	 * @param recordedAt observation time
	 * @return one approved version per KPI that was effective at observation time
	 */
	public List<Version> effectiveVersions(UUID service, Instant recordedAt) {
		return jdbc.query("""
				SELECT d.id AS definition_id, d.code, v.*
				FROM kpi_definition d JOIN LATERAL (
				    SELECT id, version_number, schema_content, status, effective_from
				    FROM kpi_definition_version
				    WHERE definition_id = d.id AND status = 'APPROVED' AND effective_from <= ?
				    ORDER BY effective_from DESC LIMIT 1
				) v ON true
				WHERE d.service_id = ? ORDER BY d.code
				""", (row, index) -> readVersion(new Definition(row.getObject("definition_id", UUID.class), service,
				row.getString("code"), null), row), recordedAt.atOffset(ZoneOffset.UTC), service);
	}

	/** @param definition locked KPI identity
	 * @param version proposed approved version number
	 * @param effective proposed effective start
	 * @return whether number and date follow every previously approved version
	 */
	private boolean followsApprovedVersions(UUID definition, int version, Instant effective) {
		return Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT NOT EXISTS (
				    SELECT 1 FROM kpi_definition_version
				    WHERE definition_id = ? AND status = 'APPROVED' AND (version_number >= ? OR effective_from >= ?)
				)
				""", Boolean.class, definition, version, effective.atOffset(ZoneOffset.UTC)));
	}

	/** @param service owning service for both references
	 * @param effective time at which the ratio goes live
	 * @param numerator normalized numerator code
	 * @param denominator normalized denominator code
	 * @return whether both codes have effective numeric, non-ratio versions
	 */
	private boolean hasNumericRatioInputs(UUID service, Instant effective, String numerator, String denominator) {
		return Integer.valueOf(2).equals(jdbc.queryForObject("""
				SELECT count(*) FROM kpi_definition d JOIN LATERAL (
				    SELECT schema_content FROM kpi_definition_version v
				    WHERE v.definition_id = d.id AND v.status = 'APPROVED' AND v.effective_from <= ?
				    ORDER BY v.effective_from DESC LIMIT 1
				) effective ON true
				WHERE d.service_id = ? AND d.code IN (?, ?)
				  AND effective.schema_content ->> 'valueType' IN ('INTEGER', 'DECIMAL')
				  AND effective.schema_content -> 'aggregation' ->> 'method' <> 'RATIO'
				""", Integer.class, effective.atOffset(ZoneOffset.UTC), service, numerator, denominator));
	}

	/** @param definition owning definition projection
	 * @param row row containing persisted version fields
	 * @return version projection
	 * @throws SQLException if any projection column cannot be read
	 */
	private Version readVersion(Definition definition, ResultSet row) throws SQLException {
		OffsetDateTime effective = row.getObject("effective_from", OffsetDateTime.class);
		return new Version(row.getObject("id", UUID.class), definition.id(), definition.code(), row.getInt("version_number"),
				Status.valueOf(row.getString("status")), effective == null ? null : effective.toInstant(),
				json.readValue(row.getString("schema_content"), KpiSchema.class));
	}

	/** @param <T> item type
	 * @param rows bounded result with one optional lookahead row
	 * @param limit requested page size
	 * @param offset requested offset
	 * @return page with a next-page indicator
	 */
	private <T> Page<T> page(List<T> rows, int limit, int offset) {
		return new Page<>(List.copyOf(rows.subList(0, Math.min(rows.size(), limit))), limit, offset, rows.size() > limit);
	}

	/** @param version affected version UUID
	 * @param actor authenticated actor UUID
	 * @param event successful workflow event code
	 * @param correlationId request audit reference
	 */
	private void audit(UUID version, UUID actor, String event, String correlationId) {
		jdbc.update("""
				INSERT INTO kpi_definition_event (id, version_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, ?, ?)
				""", UUID.randomUUID(), version, actor, event, correlationId);
	}

	/** KPI version workflow states. */
	public enum Status { DRAFT, SUBMITTED, APPROVED }

	/** Supported transition outcomes. */
	public enum TransitionOutcome { OK, NOT_FOUND, STATE_CONFLICT, EFFECTIVE_CONFLICT, RATIO_INPUTS_REQUIRED }

	/** @param id stable definition UUID
	 * @param serviceId owning service UUID
	 * @param code stable service-local code
	 * @param effectiveVersion active version number at read time, if any
	 */
	public record Definition(UUID id, UUID serviceId, String code, Integer effectiveVersion) {}

	/** @param id immutable version UUID
	 * @param definitionId owning definition UUID
	 * @param code stable KPI code
	 * @param version version number
	 * @param status workflow state
	 * @param effectiveFrom time the approved version takes effect
	 * @param schema immutable configuration
	 */
	public record Version(UUID id, UUID definitionId, String code, int version, Status status, Instant effectiveFrom,
			KpiSchema schema) {}

	/** @param outcome transition outcome
	 * @param version resulting version on success
	 */
	public record Transition(TransitionOutcome outcome, Version version) {}

	/** @param <T> item type
	 * @param items current page
	 * @param limit requested page size
	 * @param offset requested offset
	 * @param hasNext whether the next page exists
	 */
	public record Page<T>(List<T> items, int limit, int offset, boolean hasNext) {}
}
