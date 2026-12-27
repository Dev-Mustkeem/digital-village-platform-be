package com.digitalvillage.identityaccess.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.shared.security.Sha256;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Issues, verifies and revokes service-scoped KPI integration credentials. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class IntegrationKeys {
	private static final Pattern TOKEN = Pattern.compile("[0-9a-f-]{36}\\.[A-Za-z0-9_-]{43}");
	private final SecureRandom random = new SecureRandom();
	private final JdbcTemplate jdbc;

	/** @param jdbc credential persistence */
	public IntegrationKeys(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param provider verified provider scope
	 * @param service verified service scope
	 * @param maximum maximum number of records to fetch, including lookahead
	 * @param offset number of records to skip
	 * @return public key metadata ordered newest first
	 */
	public List<Metadata> list(UUID provider, UUID service, int maximum, int offset) {
		return jdbc.query("""
				SELECT id, name, operation, created_at, expires_at, last_used_at, revoked_at,
				    CASE WHEN revoked_at IS NOT NULL THEN 'REVOKED'
				         WHEN expires_at <= statement_timestamp() THEN 'EXPIRED' ELSE 'ACTIVE' END AS status
				FROM integration_api_key WHERE provider_id = ? AND service_id = ?
				ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
				""", (row, index) -> new Metadata(row.getObject("id", UUID.class), row.getString("name"),
				row.getString("operation"), Status.valueOf(row.getString("status")),
				row.getObject("created_at", OffsetDateTime.class).toInstant(), row.getObject("expires_at", OffsetDateTime.class).toInstant(),
				instant(row.getObject("last_used_at", OffsetDateTime.class)), instant(row.getObject("revoked_at", OffsetDateTime.class))),
				provider, service, maximum, offset);
	}

	/** @param time optional key timestamp
	 * @return UTC instant or null when the event has not occurred
	 */
	private Instant instant(OffsetDateTime time) {
		return time == null ? null : time.toInstant();
	}

	/** @param provider owning provider UUID
	 * @param service credential service UUID
	 * @param name credential display label
	 * @param days validity period in days
	 * @param actor authenticated owner
	 * @param correlationId audit reference
	 * @return issuance receipt including the one-time secret
	 */
	public Issued issue(UUID provider, UUID service, String name, int days, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		byte[] secret = new byte[32];
		random.nextBytes(secret);
		String token = id + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
		Instant expiration = jdbc.queryForObject("""
				INSERT INTO integration_api_key (id, provider_id, service_id, name, secret_hash, expires_at)
				VALUES (?, ?, ?, ?, ?, statement_timestamp() + ? * INTERVAL '24 hours')
				RETURNING expires_at
				""", OffsetDateTime.class, id, provider, service, name, hash(token), days).toInstant();
		audit(id, actor, "API_KEY_CREATED", null, correlationId);
		return new Issued(id, provider, service, name, expiration, token);
	}

	/** @param authorization submitted Authorization header
	 * @return active scope when the secret matches, or null
	 */
	public Scope authenticate(String authorization) {
		if (authorization == null || authorization.length() != 87
				|| !authorization.regionMatches(true, 0, "ApiKey ", 0, 7)) {
			return null;
		}
		String token = authorization.substring(7);
		if (!TOKEN.matcher(token).matches()) {
			return null;
		}
		UUID id;
		try {
			id = UUID.fromString(token.substring(0, 36));
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
		byte[] digest = hash(token);
		return jdbc.query("""
				SELECT provider_id, service_id, secret_hash FROM integration_api_key
				WHERE id = ? AND revoked_at IS NULL AND expires_at > statement_timestamp() AND operation = 'kpi.ingest'
				""", rows -> {
			return rows.next() && MessageDigest.isEqual(digest, rows.getBytes("secret_hash"))
					? new Scope(id, rows.getObject("provider_id", UUID.class), rows.getObject("service_id", UUID.class)) : null;
		}, id);
	}

	/** @param scope previously authenticated scope
	 * @return whether the credential is still valid and held stable for this transaction
	 */
	public boolean lockCurrent(Scope scope) {
		return Boolean.TRUE.equals(jdbc.query("""
				SELECT id FROM integration_api_key WHERE id = ? AND provider_id = ? AND service_id = ?
				  AND revoked_at IS NULL AND expires_at > statement_timestamp() AND operation = 'kpi.ingest' FOR SHARE
				""", rows -> { return rows.next(); }, scope.keyId(), scope.providerId(), scope.serviceId()));
	}

	/** @param scope authenticated scope
	 * @return whether the key remains valid and last-used timestamp was updated
	 */
	public boolean markUsed(Scope scope) {
		return jdbc.update("""
				UPDATE integration_api_key SET last_used_at = GREATEST(last_used_at, statement_timestamp())
				WHERE id = ? AND revoked_at IS NULL AND expires_at > statement_timestamp()
				""", scope.keyId()) == 1;
	}

	/** @param provider owning provider UUID
	 * @param service credential service UUID
	 * @param id credential lookup UUID
	 * @param actor authenticated owner
	 * @param reason operational revocation reason
	 * @param correlationId request audit reference
	 * @return whether the credential exists in this scope
	 */
	public boolean revoke(UUID provider, UUID service, UUID id, UUID actor, String reason, String correlationId) {
		int changed = jdbc.update("""
				UPDATE integration_api_key SET revoked_at = statement_timestamp()
				WHERE id = ? AND provider_id = ? AND service_id = ? AND revoked_at IS NULL
				""", id, provider, service);
		if (changed == 1) {
			audit(id, actor, "API_KEY_REVOKED", reason, correlationId);
			return true;
		}
		return Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT 1 FROM integration_api_key WHERE id = ? AND provider_id = ? AND service_id = ?)
				""", Boolean.class, id, provider, service));
	}

	/** @param token one-time high-entropy credential
	 * @return digest persisted or verified by the registry
	 */
	private byte[] hash(String token) {
		return Sha256.digest(token.getBytes(StandardCharsets.US_ASCII));
	}

	/** @param id key UUID
	 * @param actor authenticated owner
	 * @param event safe event identifier
	 * @param reason optional revocation justification
	 * @param correlationId request audit reference
	 */
	private void audit(UUID id, UUID actor, String event, String reason, String correlationId) {
		jdbc.update("""
				INSERT INTO integration_api_key_event (id, key_id, actor_account_id, event_type, reason, correlation_id)
				VALUES (?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), id, actor, event, reason, correlationId);
	}

	/** @param keyId authenticated credential ID
	 * @param providerId owning provider UUID
	 * @param serviceId scoped service UUID
	 */
	public record Scope(UUID keyId, UUID providerId, UUID serviceId) {}

	/** Provider-visible integration credential states. */
	public enum Status { ACTIVE, EXPIRED, REVOKED }

	/** @param id public key lookup identifier
	 * @param name operational display label
	 * @param operation credential's scoped operation
	 * @param status current credential state
	 * @param createdAt issuance timestamp
	 * @param expiresAt expiration timestamp
	 * @param lastUsedAt latest admitted use, if any
	 * @param revokedAt revocation timestamp, if any
	 */
	public record Metadata(UUID id, String name, String operation, Status status, Instant createdAt, Instant expiresAt,
			Instant lastUsedAt, Instant revokedAt) {}

	/** @param id public key lookup identifier
	 * @param providerId owning provider UUID
	 * @param serviceId scoped service UUID
	 * @param name operational label
	 * @param expiresAt key expiry instant
	 * @param apiKey raw credential returned once
	 */
	public record Issued(UUID id, UUID providerId, UUID serviceId, String name, Instant expiresAt, String apiKey) {
		/** @return diagnostic description containing only the public identifier */
		@Override
		public String toString() {
			return "Issued integration key " + id;
		}
	}
}
