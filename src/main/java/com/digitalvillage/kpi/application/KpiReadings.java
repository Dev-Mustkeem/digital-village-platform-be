package com.digitalvillage.kpi.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.digitalvillage.kpi.application.KpiObservation.Input;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

/** Owns ingestion rate state, replay receipts, immutable readings and the transactional outbox. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class KpiReadings {
	private static final int REQUESTS_PER_MINUTE = 120;
	private static final String RECEIPT_FIELDS = "id, asset_id, recorded_at, ingested_at, reading_count, correlation_id";
	private final JdbcTemplate jdbc;
	private final ObjectMapper json;
	private final ObjectReader values;

	/** @param jdbc ingestion persistence
	 * @param json scalar reading serialization
	 */
	public KpiReadings(JdbcTemplate jdbc, ObjectMapper json) {
		this.jdbc = jdbc;
		this.json = json;
		this.values = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
	}

	/** @param provider provider from the verified owner scope
	 * @param service verified service UUID
	 * @param asset verified asset UUID
	 * @param windowStart inclusive earliest recorded time
	 * @param windowEnd inclusive latest recorded time
	 * @return one latest accepted reading per stable KPI code, sorted by code
	 */
	public List<LatestReading> latest(UUID provider, UUID service, UUID asset, Instant windowStart, Instant windowEnd) {
		return jdbc.query("""
				SELECT * FROM (
				    SELECT DISTINCT ON (d.id)
				        d.code, v.id AS definition_version_id, v.version_number,
				        r.value, r.unit, i.recorded_at, i.ingested_at
				    FROM kpi_ingestion_receipt i
				    JOIN kpi_reading r ON r.receipt_id = i.id
				    JOIN kpi_definition_version v ON v.id = r.definition_version_id
				    JOIN kpi_definition d ON d.id = v.definition_id AND d.service_id = i.service_id
				    WHERE i.provider_id = ? AND i.service_id = ? AND i.asset_id = ?
				      AND i.recorded_at BETWEEN ? AND ?
				    ORDER BY d.id, i.recorded_at DESC, i.ingested_at DESC, i.id DESC
				) latest ORDER BY code
				""", (row, index) -> new LatestReading(row.getString("code"), values.readTree(row.getString("value")),
				row.getString("unit"), row.getObject("recorded_at", OffsetDateTime.class).toInstant(),
				row.getObject("ingested_at", OffsetDateTime.class).toInstant(), row.getObject("definition_version_id", UUID.class),
				row.getInt("version_number")), provider, service, asset, windowStart.atOffset(ZoneOffset.UTC),
				windowEnd.atOffset(ZoneOffset.UTC));
	}

	/** @param provider provider from the credential
	 * @param service service from the credential
	 * @return whether the request fits the shared provider-service minute window
	 */
	public boolean admit(UUID provider, UUID service) {
		return Boolean.TRUE.equals(jdbc.query("""
				INSERT INTO kpi_ingestion_rate (provider_id, service_id, window_start, requests)
				VALUES (?, ?, date_trunc('minute', statement_timestamp()), 1)
				ON CONFLICT (provider_id, service_id) DO UPDATE
				SET window_start = EXCLUDED.window_start, requests = CASE
				    WHEN kpi_ingestion_rate.window_start < EXCLUDED.window_start THEN 1 ELSE kpi_ingestion_rate.requests + 1 END
				WHERE kpi_ingestion_rate.window_start < EXCLUDED.window_start OR kpi_ingestion_rate.requests < ?
				RETURNING requests
				""", rows -> { return rows.next(); }, provider, service, REQUESTS_PER_MINUTE));
	}

	/** @return current database time for timestamp admissibility */
	public Instant now() {
		return jdbc.queryForObject("SELECT statement_timestamp()", OffsetDateTime.class).toInstant();
	}

	/** @param provider provider from the credential
	 * @param service service from the credential
	 * @param key client retry key
	 * @return matching receipt and payload fingerprint, or null
	 */
	public Accepted replay(UUID provider, UUID service, String key) {
		return jdbc.query("SELECT " + RECEIPT_FIELDS + ", payload_hash FROM kpi_ingestion_receipt "
				+ "WHERE provider_id = ? AND service_id = ? AND idempotency_key = ?", rows -> {
			return rows.next() ? new Accepted(receipt(rows), rows.getBytes("payload_hash")) : null;
		}, provider, service, key);
	}

	/** @param provider provider from the credential
	 * @param service service from the credential
	 * @param id receipt identifier
	 * @return receipt within the credential scope, or null
	 */
	public Receipt find(UUID provider, UUID service, UUID id) {
		return jdbc.query("SELECT " + RECEIPT_FIELDS + " FROM kpi_ingestion_receipt "
				+ "WHERE provider_id = ? AND service_id = ? AND id = ?", rows -> {
			return rows.next() ? receipt(rows) : null;
		}, provider, service, id);
	}

	/** @param provider verified provider scope
	 * @param service verified service scope
	 * @param maximum maximum number of results to fetch, including lookahead
	 * @param offset number of stored receipts to skip
	 * @return accepted receipts from the last 30 days, newest first
	 */
	public List<Receipt> recent(UUID provider, UUID service, int maximum, int offset) {
		return jdbc.query("SELECT " + RECEIPT_FIELDS + " FROM kpi_ingestion_receipt " + """
				WHERE provider_id = ? AND service_id = ?
				  AND ingested_at >= statement_timestamp() - INTERVAL '30 days'
				ORDER BY ingested_at DESC, id DESC LIMIT ? OFFSET ?
				""", (row, index) -> receipt(row), provider, service, maximum, offset);
	}

	/** @param origin verified provider, service and asset placement
	 * @param input validated request and fingerprint
	 * @param readings values validated against effective versions
	 * @param correlationId request audit reference
	 * @return committed receipt, or null if another request claimed the idempotency key
	 */
	public Receipt store(Origin origin, Input input, List<Reading> readings, String correlationId) {
		UUID id = UUID.randomUUID();
		Receipt receipt = jdbc.query("""
				INSERT INTO kpi_ingestion_receipt (id, provider_id, service_id, asset_id, village_id, credential_id,
				    idempotency_key, payload_hash, recorded_at, reading_count, correlation_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (provider_id, service_id, idempotency_key) DO NOTHING
				RETURNING
				""" + RECEIPT_FIELDS, rows -> {
			return rows.next() ? receipt(rows) : null;
		}, id, origin.providerId(), origin.serviceId(), origin.assetId(), origin.villageId(), origin.credentialId(),
				input.idempotencyKey(), input.fingerprint(), input.recordedAt().atOffset(ZoneOffset.UTC), readings.size(),
				correlationId);
		if (receipt == null) {
			return null;
		}
		jdbc.batchUpdate("""
				INSERT INTO kpi_reading (receipt_id, definition_version_id, value, unit) VALUES (?, ?, CAST(? AS jsonb), ?)
				""", readings.stream().map(reading -> new Object[]{id, reading.versionId(),
				json.writeValueAsString(reading.value()), reading.unit()}).toList());
		jdbc.update("""
				INSERT INTO kpi_ingestion_outbox (id, receipt_id, event_type) VALUES (?, ?, 'KPI_READINGS_ACCEPTED')
				""", UUID.randomUUID(), id);
		return receipt;
	}

	/** @param row result row containing public receipt fields
	 * @return receipt projection
	 * @throws SQLException when a stored column cannot be read
	 */
	private Receipt receipt(ResultSet row) throws SQLException {
		return new Receipt(row.getObject("id", UUID.class), row.getObject("asset_id", UUID.class),
				row.getObject("recorded_at", OffsetDateTime.class).toInstant(),
				row.getObject("ingested_at", OffsetDateTime.class).toInstant(), row.getInt("reading_count"),
				row.getString("correlation_id"));
	}

	/** @param providerId owning provider
	 * @param serviceId scoped service
	 * @param assetId verified asset
	 * @param villageId primary Village at acceptance
	 * @param credentialId authenticating credential
	 */
	public record Origin(UUID providerId, UUID serviceId, UUID assetId, UUID villageId, UUID credentialId) {}

	/** @param versionId effective immutable KPI schema version
	 * @param value validated scalar
	 * @param unit version's unit, null for nonnumeric readings
	 */
	public record Reading(UUID versionId, Object value, String unit) {}

	/** @param code stable KPI code
	 * @param value accepted typed JSON scalar
	 * @param unit original unit, null for nonnumeric values
	 * @param recordedAt observation time
	 * @param ingestedAt acceptance time
	 * @param definitionVersionId exact definition version UUID used for validation
	 * @param definitionVersion version number used for validation
	 */
	public record LatestReading(String code, JsonNode value, String unit, Instant recordedAt, Instant ingestedAt,
			UUID definitionVersionId, int definitionVersion) {}

	/** @param id receipt UUID
	 * @param assetId registered asset UUID
	 * @param recordedAt observation time
	 * @param ingestedAt acceptance time
	 * @param readingCount persisted value count
	 * @param correlationId original acceptance correlation identifier
	 */
	public record Receipt(UUID id, UUID assetId, Instant recordedAt, Instant ingestedAt, int readingCount, String correlationId) {}

	/** @param receipt original acceptance
	 * @param fingerprint canonical replay fingerprint
	 */
	public record Accepted(Receipt receipt, byte[] fingerprint) {}
}
