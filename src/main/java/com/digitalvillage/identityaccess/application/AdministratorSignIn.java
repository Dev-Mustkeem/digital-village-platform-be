package com.digitalvillage.identityaccess.application;

import java.util.UUID;

import com.digitalvillage.identityaccess.application.AdministratorSessions.Tokens;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verifies administrator credentials, performs initial password changes, and starts sessions. */
@Service
public class AdministratorSignIn {
	private final JdbcTemplate jdbc;
	private final PasswordEncoder encoder;
	private final AdministratorSessions sessions;
	private final CredentialAttempts attempts;
	private final String dummyHash;

	/** @param jdbc identity SQL access
	 * @param encoder password hashing service
	 * @param sessions administrator session lifecycle
	 * @param attempts shared credential rate limiter
	 */
	public AdministratorSignIn(JdbcTemplate jdbc, PasswordEncoder encoder, AdministratorSessions sessions, CredentialAttempts attempts) {
		this.jdbc = jdbc;
		this.encoder = encoder;
		this.sessions = sessions;
		this.attempts = attempts;
		this.dummyHash = encoder.encode(UUID.randomUUID().toString());
	}

	/**
	 * @param email submitted identifier
	 * @param password submitted password
	 * @param source immediate network peer
	 * @return credential outcome or a newly issued access token
	 */
	@Transactional
	public Result login(String email, String password, String source) {
		if (!sessions.available()) {
			return new Result(Outcome.UNAVAILABLE, null);
		}
		Check check = check(email, password, source);
		if (check.outcome() != Outcome.OK) {
			return new Result(check.outcome(), null);
		}
		Account account = check.account();
		if (account.changeRequired()) {
			return new Result(Outcome.CHANGE_REQUIRED, null);
		}
		return new Result(Outcome.OK, sessions.start(account.id(), account.version()));
	}

	/**
	 * @param email submitted identifier
	 * @param initialPassword current temporary password
	 * @param replacement new password
	 * @param source immediate network peer
	 * @return credential-change outcome
	 */
	@Transactional
	public Outcome changeInitialPassword(String email, String initialPassword, String replacement, String source) {
		Check check = check(email, initialPassword, source);
		if (check.outcome() != Outcome.OK) {
			return check.outcome();
		}
		Account account = check.account();
		if (!account.changeRequired()) {
			return Outcome.INVALID;
		}
		if (!CredentialRules.acceptable(replacement) || replacement.equals(initialPassword)) {
			return Outcome.INVALID_REPLACEMENT;
		}
		jdbc.update("""
				UPDATE account SET password_hash = ?, password_change_required = false,
				authorization_version = authorization_version + 1 WHERE id = ?
				""", encoder.encode(replacement), account.id());
		jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE account_id = ? AND revoked_at IS NULL", account.id());
		return Outcome.OK;
	}

	/** @param email submitted identifier
	 * @param password submitted password
	 * @param source immediate network peer
	 * @return verification result
	 */
	private Check check(String email, String password, String source) {
		if (!attempts.consume("source:" + source, 50)) {
			return new Check(Outcome.LIMITED, null);
		}
		Account account = jdbc.query("""
				SELECT id, password_hash, status, password_change_required, authorization_version
				FROM account WHERE login_identifier = ? FOR UPDATE
				""", rows -> rows.next() ? new Account(rows.getObject("id", UUID.class), rows.getString("password_hash"),
						rows.getString("status"), rows.getBoolean("password_change_required"),
						rows.getLong("authorization_version")) : null, email);
		if (account != null && !attempts.consume("account:" + account.id(), 10)) {
			return new Check(Outcome.LIMITED, null);
		}
		String hash = account == null ? dummyHash : account.hash();
		boolean matches = encoder.matches(password, hash);
		return matches && account != null && "ACTIVE".equals(account.status())
				? new Check(Outcome.OK, account) : new Check(Outcome.INVALID, null);
	}

	/** Outcomes shared by password change and login. */
	public enum Outcome { OK, INVALID, CHANGE_REQUIRED, INVALID_REPLACEMENT, LIMITED, UNAVAILABLE }

	/** @param outcome sign-in outcome
	 * @param tokens token pair, present after successful login
	 */
	public record Result(Outcome outcome, Tokens tokens) {}

	/** @param outcome credential verification status
	 * @param account resolved account on success
	 */
	private record Check(Outcome outcome, Account account) {}

	/** @param id account ID
	 * @param hash persisted password hash
	 * @param status account state
	 * @param changeRequired whether first-use password change is pending
	 * @param version current authorization version
	 */
	private record Account(UUID id, String hash, String status, boolean changeRequired, long version) {}
}
