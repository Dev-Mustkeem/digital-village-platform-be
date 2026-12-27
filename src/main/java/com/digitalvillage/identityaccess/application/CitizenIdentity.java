package com.digitalvillage.identityaccess.application;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.identityaccess.application.AdministratorSessions.Tokens;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns citizen credentials, the self-only role, and short-lived session issuance. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class CitizenIdentity {
	private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9._-]{2,31}");
	private static final Pattern INDIAN_MOBILE = Pattern.compile("[6-9][0-9]{9}");
	private static final Pattern INTERNATIONAL_PHONE = Pattern.compile("\\+[1-9][0-9]{7,14}");
	private static final String PREFIX = "citizen:";
	private final JdbcTemplate jdbc;
	private final PasswordEncoder encoder;
	private final AdministratorSessions sessions;
	private final CredentialAttempts attempts;
	private final String dummyHash;

	/** @param jdbc Identity persistence
	 * @param encoder password hashing
	 * @param sessions shared session and JWT lifecycle
	 * @param attempts PostgreSQL credential admission counter
	 */
	public CitizenIdentity(JdbcTemplate jdbc, PasswordEncoder encoder, AdministratorSessions sessions, CredentialAttempts attempts) {
		this.jdbc = jdbc;
		this.encoder = encoder;
		this.sessions = sessions;
		this.attempts = attempts;
		this.dummyHash = encoder.encode(UUID.randomUUID().toString());
	}

	/** @param email submitted citizen email
	 * @param phoneNumber submitted citizen phone
	 * @return normalized contact identifiers or null when one is invalid
	 */
	public Contact normalizeContact(String email, String phoneNumber) {
		String normalizedEmail = email(email);
		String normalizedPhone = phone(phoneNumber);
		return normalizedEmail == null || normalizedPhone == null ? null : new Contact(normalizedEmail, normalizedPhone);
	}

	/** @param value submitted email address
	 * @return normalized email or null when invalid
	 */
	private String email(String value) {
		if (value == null || value.length() > 254 || value.codePoints().anyMatch(Character::isISOControl)) {
			return null;
		}
		try {
			return CredentialRules.email(value);
		}
		catch (IllegalArgumentException invalid) {
			return null;
		}
	}

	/** @param value submitted phone number
	 * @return canonical international phone, or null when invalid
	 */
	private String phone(String value) {
		if (value == null || value.length() > 32) {
			return null;
		}
		String candidate = value.strip();
		if (INDIAN_MOBILE.matcher(candidate).matches()) {
			return "+91" + candidate;
		}
		return INTERNATIONAL_PHONE.matcher(candidate).matches() ? candidate : null;
	}

	/** @param source direct network peer
	 * @return whether another signup attempt is permitted
	 */
	public boolean admitSignup(String source) {
		return attempts.consume("citizen-signup:" + source, 10);
	}

	/** @param contact normalized citizen contact identifiers
	 * @param password validated initial citizen password
	 * @return new account ID or null if either identifier is already assigned
	 */
	public UUID create(Contact contact, String password) {
		UUID id = UUID.randomUUID();
		if (!saveContact(id, contact)) {
			return null;
		}
		jdbc.update("""
				INSERT INTO account (id, login_identifier, password_hash, status, password_change_required)
				VALUES (?, ?, ?, 'ACTIVE', false)
				""", id, PREFIX + id, encoder.encode(password));
		jdbc.update("INSERT INTO citizen_access_grant (account_id) VALUES (?)", id);
		return id;
	}

	/** @param email submitted login email, or null for phone login
	 * @param phoneNumber submitted login phone, or null for email login
	 * @param password submitted credential
	 * @param source direct network peer
	 * @return verified citizen session or a safe login outcome
	 */
	public Login login(String email, String phoneNumber, String password, String source) {
		if ((email == null) == (phoneNumber == null) || !validPassword(password)) {
			return new Login(Outcome.INVALID, null);
		}
		String normalizedEmail = email(email);
		String normalizedPhone = phone(phoneNumber);
		if (normalizedEmail == null && normalizedPhone == null) {
			return new Login(Outcome.INVALID, null);
		}
		if (!sessions.available()) {
			return new Login(Outcome.UNAVAILABLE, null);
		}
		if (!attempts.consume("source:" + source, 50)) {
			return new Login(Outcome.LIMITED, null);
		}
		Account account = jdbc.query("""
				SELECT a.id, a.password_hash, a.status, a.password_change_required, a.authorization_version
				FROM account a JOIN citizen_contact c ON c.account_id = a.id
				WHERE c.email = ? OR c.phone_number = ? FOR UPDATE OF a
				""", rows -> {
			return rows.next() ? account(rows) : null;
		}, normalizedEmail, normalizedPhone);
		Outcome outcome = verify(account, password);
		return outcome == Outcome.OK ? new Login(Outcome.OK, sessions.start(account.id(), account.version()))
				: new Login(outcome, null);
	}

	/** @param username legacy citizen username
	 * @param password existing account password
	 * @param contact normalized replacement login identifiers
	 * @param source direct network peer
	 * @return account upgraded in place or a safe credential failure
	 */
	public Upgrade upgrade(String username, String password, Contact contact, String source) {
		String legacy = username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
		if (!USERNAME.matcher(legacy).matches() || !validPassword(password)) {
			return new Upgrade(Outcome.INVALID, null);
		}
		if (!attempts.consume("source:" + source, 50)) {
			return new Upgrade(Outcome.LIMITED, null);
		}
		Account account = jdbc.query("""
				SELECT a.id, a.password_hash, a.status, a.password_change_required, a.authorization_version
				FROM account a JOIN citizen_access_grant g ON g.account_id = a.id
				WHERE a.login_identifier = ? AND NOT EXISTS (SELECT 1 FROM citizen_contact c WHERE c.account_id = a.id)
				FOR UPDATE OF a
				""", rows -> {
			return rows.next() ? account(rows) : null;
		}, PREFIX + legacy);
		Outcome outcome = verify(account, password);
		if (outcome != Outcome.OK) {
			return new Upgrade(outcome, null);
		}
		return saveContact(account.id(), contact) ? new Upgrade(Outcome.OK, account.id())
				: new Upgrade(Outcome.CONTACT_UNAVAILABLE, null);
	}

	/** @param account current authenticated account
	 * @return citizen contact data for self access, or null when denied
	 */
	public Contact lockContact(UUID account) {
		return jdbc.query("""
				SELECT t.email, t.phone_number FROM account a JOIN citizen_access_grant c ON c.account_id = a.id
				JOIN role_permission p ON p.role_code = c.role_code AND p.permission_code = 'citizen.self.read'
				LEFT JOIN citizen_contact t ON t.account_id = a.id
				WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required FOR SHARE OF a, c, p
				""", rows -> {
			return rows.next() ? new Contact(rows.getString("email"), rows.getString("phone_number")) : null;
		}, account);
	}

	/** @param id target citizen account ID
	 * @param contact normalized and validated contact identifiers
	 * @return whether both identifiers were reserved atomically
	 */
	private boolean saveContact(UUID id, Contact contact) {
		return jdbc.update("""
				INSERT INTO citizen_contact (account_id, email, phone_number) VALUES (?, ?, ?) ON CONFLICT DO NOTHING
				""", id, contact.email(), contact.phoneNumber()) == 1;
	}

	/** @param row account projection
	 * @return credential verification state
	 * @throws java.sql.SQLException when a field cannot be read
	 */
	private Account account(java.sql.ResultSet row) throws java.sql.SQLException {
		return new Account(row.getObject("id", UUID.class), row.getString("password_hash"), row.getString("status"),
				row.getBoolean("password_change_required"), row.getLong("authorization_version"));
	}

	/** @param password submitted credential
	 * @return whether the credential is present and bounded
	 */
	private boolean validPassword(String password) {
		return password != null && !password.isEmpty() && password.codePointCount(0, password.length()) <= 128;
	}

	/** @param account resolved account or null
	 * @param password submitted credential
	 * @return safe credential outcome
	 */
	private Outcome verify(Account account, String password) {
		if (account != null && !attempts.consume("account:" + account.id(), 10)) {
			return Outcome.LIMITED;
		}
		boolean match = encoder.matches(password, account == null ? dummyHash : account.hash());
		return match && account != null && "ACTIVE".equals(account.status()) && !account.changeRequired()
				? Outcome.OK : Outcome.INVALID;
	}

	/** Citizen sign-in outcomes. */
	public enum Outcome { OK, INVALID, LIMITED, UNAVAILABLE, CONTACT_UNAVAILABLE }

	/** @param email normalized citizen email, or null for a legacy profile
	 * @param phoneNumber canonical phone, or null for a legacy profile
	 */
	public record Contact(String email, String phoneNumber) {}

	/** @param outcome authentication outcome
	 * @param tokens issued access and refresh token pair on success
	 */
	public record Login(Outcome outcome, Tokens tokens) {}

	/** @param outcome one-time upgrade outcome
	 * @param accountId existing account on success
	 */
	public record Upgrade(Outcome outcome, UUID accountId) {}

	/** @param id account UUID
	 * @param hash stored password hash
	 * @param status account lifecycle state
	 * @param changeRequired whether initial password replacement is pending
	 * @param version current authorization version
	 */
	private record Account(UUID id, String hash, String status, boolean changeRequired, long version) {}
}
