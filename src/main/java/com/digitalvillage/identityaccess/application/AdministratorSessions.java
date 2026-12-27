package com.digitalvillage.identityaccess.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.identityaccess.infrastructure.AdministratorTokenIssuer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues rotating refresh credentials and manages the lifetime of administrator sessions. */
@Service
public class AdministratorSessions {
	private static final Duration SESSION_LIFETIME = Duration.ofHours(8);
	private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
	private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();
	private final SecureRandom random = new SecureRandom();
	private final JdbcTemplate jdbc;
	private final AdministratorTokenIssuer issuer;

	/** @param jdbc identity persistence
	 * @param issuer configured JWT issuer
	 */
	public AdministratorSessions(JdbcTemplate jdbc, AdministratorTokenIssuer issuer) {
		this.jdbc = jdbc;
		this.issuer = issuer;
	}

	/** @return whether access-token issuance is available */
	public boolean available() {
		return issuer.available();
	}

	/**
	 * @param account authenticated account
	 * @param version current authorization version
	 * @return initial access and refresh pair
	 */
	@Transactional
	public Tokens start(UUID account, long version) {
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		UUID session = UUID.randomUUID();
		Instant expiry = now.plus(SESSION_LIFETIME);
		jdbc.update("INSERT INTO auth_session (id, account_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
				session, account, Timestamp.from(now), Timestamp.from(expiry));
		return issue(account, session, version, now, expiry);
	}

	/**
	 * Serializes refresh requests per session and commits replay revocation before returning.
	 *
	 * @param token submitted opaque refresh credential
	 * @param correlationId request audit reference
	 * @return fresh pair or null for an invalid, expired, revoked, or reused credential
	 */
	@Transactional
	public Tokens rotate(String token, String correlationId) {
		byte[] digest = digest(token);
		Session session = lock(digest);
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		if (session == null || session.revoked() || !session.expiry().isAfter(now)) {
			return null;
		}
		int consumed = jdbc.update("""
				UPDATE refresh_credential SET consumed_at = statement_timestamp()
				WHERE token_digest = ? AND consumed_at IS NULL
				""", digest);
		if (consumed == 0) {
			revoke(session, correlationId, "REFRESH_TOKEN_REUSED");
			return null;
		}
		Long version = jdbc.query("""
				SELECT authorization_version FROM account
				WHERE id = ? AND status = 'ACTIVE' AND NOT password_change_required
				""", rows -> rows.next() ? rows.getLong(1) : null, session.account());
		if (version == null) {
			revoke(session, correlationId, "SESSION_ACCOUNT_INACTIVE");
			return null;
		}
		return issue(session.account(), session.id(), version, now, session.expiry());
	}

	/**
	 * @param token submitted refresh credential, which may already have been rotated
	 * @param correlationId request audit reference
	 */
	@Transactional
	public void logout(String token, String correlationId) {
		Session session = lock(digest(token));
		if (session != null && !session.revoked() && session.expiry().isAfter(Instant.now())) {
			revoke(session, correlationId, "SESSION_LOGGED_OUT");
		}
	}

	/** @param digest lookup digest or null for malformed credentials
	 * @return matching locked session or null
	 */
	private Session lock(byte[] digest) {
		if (digest == null) {
			return null;
		}
		return jdbc.query("""
				SELECT s.id, s.account_id, s.expires_at, s.revoked_at IS NOT NULL AS revoked
				FROM refresh_credential r JOIN auth_session s ON s.id = r.session_id
				WHERE r.token_digest = ? FOR UPDATE OF s
				""", rows -> rows.next() ? new Session(rows.getObject("id", UUID.class),
						rows.getObject("account_id", UUID.class), rows.getTimestamp("expires_at").toInstant(),
						rows.getBoolean("revoked")) : null, digest);
	}

	/** @param session locked session
	 * @param correlationId audit reference
	 * @param event security event type
	 */
	private void revoke(Session session, String correlationId, String event) {
		jdbc.update("UPDATE auth_session SET revoked_at = statement_timestamp() WHERE id = ?", session.id());
		jdbc.update("""
				INSERT INTO identity_security_event (id, event_type, subject_id, actor_reference, outcome, correlation_id)
				VALUES (?, ?, ?, ?, 'SUCCESS', ?)
				""", UUID.randomUUID(), event, session.account(), "session:" + session.id(), correlationId);
	}

	/** @param account account identifier
	 * @param session current session identifier
	 * @param version current authorization version
	 * @param now issuance time
	 * @param expiry session deadline
	 * @return access and refresh pair
	 */
	private Tokens issue(UUID account, UUID session, long version, Instant now, Instant expiry) {
		byte[] secret = new byte[32];
		random.nextBytes(secret);
		String refresh = TOKEN_ENCODER.encodeToString(secret);
		jdbc.update("INSERT INTO refresh_credential (token_digest, session_id, issued_at) VALUES (?, ?, ?)",
				digest(refresh), session, Timestamp.from(now));
		long seconds = Math.min(300, Duration.between(now, expiry).toSeconds());
		return new Tokens(issuer.issue(account, session, version, now, now.plusSeconds(seconds)),
				refresh, "Bearer", seconds);
	}

	/** @param token opaque credential
	 * @return SHA-256 digest of the canonical credential or null if malformed
	 * @throws IllegalStateException when SHA-256 is unavailable
	 */
	private static byte[] digest(String token) {
		if (token == null || !TOKEN_FORMAT.matcher(token).matches()) {
			return null;
		}
		byte[] decoded = Base64.getUrlDecoder().decode(token);
		if (!TOKEN_ENCODER.encodeToString(decoded).equals(token)) {
			return null;
		}
		try {
			return MessageDigest.getInstance("SHA-256").digest(decoded);
		}
		catch (NoSuchAlgorithmException failure) {
			throw new IllegalStateException("SHA-256 is unavailable", failure);
		}
	}

	/** @param accessToken signed bearer token
	 * @param refreshToken single-use renewal credential
	 * @param tokenType bearer scheme
	 * @param expiresIn effective access token validity in seconds
	 */
	public record Tokens(String accessToken, String refreshToken, String tokenType, long expiresIn) {
		/** @return redacted representation for diagnostics */
		@Override
		public String toString() {
			return "Tokens[redacted]";
		}
	}

	/** @param id session ID
	 * @param account session owner
	 * @param expiry absolute session expiry
	 * @param revoked current revocation status
	 */
	private record Session(UUID id, UUID account, Instant expiry, boolean revoked) {}
}
