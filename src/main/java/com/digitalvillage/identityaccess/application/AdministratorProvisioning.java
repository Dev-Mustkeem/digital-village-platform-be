package com.digitalvillage.identityaccess.application;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Kind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

/** Owns administrator account, scope grant, and provisioning audit persistence. */
@Service
public class AdministratorProvisioning {
	private static final SecureRandom RANDOM = new SecureRandom();
	private final JdbcTemplate jdbc;
	private final PasswordEncoder encoder;

	/** @param jdbc identity store
	 * @param encoder password hashing service
	 */
	public AdministratorProvisioning(JdbcTemplate jdbc, PasswordEncoder encoder) {
		this.jdbc = jdbc;
		this.encoder = encoder;
	}

	/**
	 * Creates the first global administrator exactly once.
	 *
	 * @param email named operator-approved administrator email
	 * @param password initial password supplied over the operator input channel
	 * @param operator deployment audit reference
	 * @return new account ID
	 * @throws IllegalStateException if bootstrap is already complete or a global grant exists
	 */
	@Transactional
	public UUID bootstrap(String email, CharSequence password, String operator) {
		boolean complete = Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT completed_at IS NOT NULL FROM admin_bootstrap WHERE singleton FOR UPDATE", Boolean.class));
		if (complete || Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT EXISTS (SELECT 1 FROM access_grant WHERE scope_kind = 'GLOBAL')", Boolean.class))) {
			throw new IllegalStateException("First-admin bootstrap already completed or global access already exists");
		}
		UUID id = create(email, password, Kind.GLOBAL, null);
		requireNewAccount(id);
		jdbc.update("UPDATE admin_bootstrap SET account_id = ?, completed_at = now() WHERE singleton", id);
		audit(id, operator, "FIRST_ADMIN_BOOTSTRAPPED");
		return id;
	}

	/**
	 * Creates a batch of scoped administrators after global bootstrap.
	 *
	 * @param admins administrators and exact scope anchors
	 * @param operator deployment audit reference
	 * @throws IllegalStateException when bootstrap has not completed or a scope is invalid
	 */
	@Transactional
	public void provision(List<ScopedAdmin> admins, String operator) {
		if (!Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT completed_at IS NOT NULL FROM admin_bootstrap WHERE singleton FOR UPDATE", Boolean.class))) {
			throw new IllegalStateException("Complete first-admin bootstrap before provisioning scoped administrators");
		}
		for (ScopedAdmin admin : admins) {
			if (admin.scope() == Kind.GLOBAL || admin.anchor() == null) {
				throw new IllegalStateException("A geographic anchor is required");
			}
			UUID id = create(admin.email(), admin.password(), admin.scope(), admin.anchor());
			requireNewAccount(id);
			audit(id, operator, "GEOGRAPHY_ADMIN_PROVISIONED");
		}
	}

	/**
	 * Resolves and locks explicit parent-level grants that confer the requested delegation.
	 *
	 * @param actor authenticated account ID
	 * @param delegation approved delegation step
	 * @return empty without a matching grant, a present empty list for a global grant, or the eligible parent scopes
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<List<UUID>> lockDelegatingGrants(UUID actor, Delegation delegation) {
		List<UUID> anchors = jdbc.query("""
				SELECT COALESCE(g.state_id, g.district_id, g.taluka_id) AS anchor FROM access_grant g
				JOIN account a ON a.id = g.account_id
				JOIN role_permission p ON p.role_code = g.role_code AND p.permission_code = 'user.create.scope'
				WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required
				  AND g.role_code = ? AND g.scope_kind = ?
				FOR SHARE OF a, g, p
				""", (rows, index) -> rows.getObject("anchor", UUID.class), actor,
				roleFor(delegation.parentScope), delegation.parentScope.name());
		return anchors.isEmpty() ? Optional.empty() : Optional.of(anchors.stream().filter(Objects::nonNull).toList());
	}

	/**
	 * Writes a subordinate admin within the transaction that locked the eligible grants and geography path.
	 *
	 * @param email normalized new login
	 * @param target authorized geography anchor
	 * @param actor authorized parent admin account
	 * @param delegation approved delegation step
	 * @param correlationId request audit reference
	 * @return newly created account and temporary credential, or null for an existing email
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public DelegatedCredential provisionDelegatedAdmin(String email, UUID target, UUID actor,
			Delegation delegation, String correlationId) {
		String temporary = initialPassword();
		UUID account = create(email, temporary, delegation.targetScope(), target);
		if (account == null) {
			return null;
		}
		jdbc.update("""
				INSERT INTO identity_security_event
				    (id, event_type, subject_id, actor_reference, outcome, correlation_id, scope_kind, scope_anchor_id)
				VALUES (?, ?, ?, ?, 'SUCCESS', ?, ?, ?)
				""", UUID.randomUUID(), delegation.targetScope().name() + "_ADMIN_DELEGATED",
				account, "account:" + actor, correlationId, delegation.targetScope().name(), target);
		return new DelegatedCredential(account, temporary);
	}

	/**
	 * @param email nominated new owner login
	 * @param provider provider scope
	 * @param actor verifying administrator
	 * @param correlationId request audit reference
	 * @return new owner account credential or null when the email already exists
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public DelegatedCredential provisionProviderOwner(String email, UUID provider, UUID actor, String correlationId) {
		String temporary = initialPassword();
		UUID account = insertAccount(email, temporary);
		if (account == null) {
			return null;
		}
		jdbc.update("""
				INSERT INTO provider_access_grant (provider_id, account_id, role_code) VALUES (?, ?, 'service_owner')
				""", provider, account);
		jdbc.update("""
				INSERT INTO identity_security_event
				    (id, event_type, subject_id, actor_reference, outcome, correlation_id, scope_kind, scope_anchor_id)
				VALUES (?, 'PROVIDER_OWNER_PROVISIONED', ?, ?, 'SUCCESS', ?, 'PROVIDER', ?)
				""", UUID.randomUUID(), account, "account:" + actor, correlationId, provider);
		return new DelegatedCredential(account, temporary);
	}

	/** @return a high-entropy temporary password */
	private String initialPassword() {
		byte[] secret = new byte[24];
		RANDOM.nextBytes(secret);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
	}

	/**
	 * @param email account login email
	 * @param password initial password
	 * @param kind scope level
	 * @param anchor scope anchor
	 * @return new account identifier or null if the email is already in use
	 * @throws IllegalArgumentException if the password fails policy
	 */
	private UUID create(String email, CharSequence password, Kind kind, UUID anchor) {
		UUID id = insertAccount(email, password);
		if (id == null) {
			return null;
		}
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, state_id, district_id, taluka_id, village_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), id, roleFor(kind), kind.name(), kind == Kind.STATE ? anchor : null,
				kind == Kind.DISTRICT ? anchor : null, kind == Kind.TALUKA ? anchor : null, kind == Kind.VILLAGE ? anchor : null);
		return id;
	}

	/** @param email new login email
	 * @param password acceptable first-use credential
	 * @return new account ID or null when the email is in use
	 * @throws IllegalArgumentException if the password fails policy
	 */
	private UUID insertAccount(String email, CharSequence password) {
		if (!CredentialRules.acceptable(password)) {
			throw new IllegalArgumentException("Initial passwords must contain 15 to 128 characters and must not repeat one character");
		}
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO account (id, login_identifier, password_hash, status, password_change_required)
				VALUES (?, ?, ?, 'ACTIVE', true)
				ON CONFLICT (login_identifier) DO NOTHING
				""", id, CredentialRules.email(email), encoder.encode(password));
		return inserted == 0 ? null : id;
	}

	/** @param kind geography grant level
	 * @return canonical administrative role code
	 */
	private static String roleFor(Kind kind) {
		return switch (kind) {
			case GLOBAL -> "super_admin";
			case STATE -> "state_admin";
			case DISTRICT -> "district_admin";
			case TALUKA -> "taluka_admin";
			case VILLAGE -> "village_admin";
		};
	}

	/** Approved immediate-child administrator delegation steps. */
	public enum Delegation {
		STATE(Kind.GLOBAL, Kind.STATE),
		DISTRICT(Kind.STATE, Kind.DISTRICT),
		TALUKA(Kind.DISTRICT, Kind.TALUKA),
		VILLAGE(Kind.TALUKA, Kind.VILLAGE);

		private final Kind parentScope;
		private final Kind targetScope;

		/** @param parentScope authorizing scope
		 * @param targetScope granted subordinate scope
		 */
		Delegation(Kind parentScope, Kind targetScope) {
			this.parentScope = parentScope;
			this.targetScope = targetScope;
		}

		/** @return granted subordinate scope level */
		public Kind targetScope() {
			return targetScope;
		}

		/** @return only role that can be assigned for this step */
		public String targetRole() {
			return roleFor(targetScope);
		}
	}

	/** @param id new account identifier
	 * @throws IllegalStateException if the requested account already exists
	 */
	private void requireNewAccount(UUID id) {
		if (id == null) {
			throw new IllegalStateException("Administrator account already exists");
		}
	}

	/** @param id affected account
	 * @param operator deployment operator reference
	 * @param event security event type
	 */
	private void audit(UUID id, String operator, String event) {
		jdbc.update("""
				INSERT INTO identity_security_event (id, event_type, subject_id, actor_reference, outcome, correlation_id)
				VALUES (?, ?, ?, ?, 'SUCCESS', ?)
				""", UUID.randomUUID(), event, id, operator, UUID.randomUUID().toString());
	}

	/** A named account and its approved geography grant.
	 * @param email login email
	 * @param password initial password
	 * @param scope geography level
	 * @param anchor geography identifier
	 */
	public record ScopedAdmin(String email, CharSequence password, Kind scope, UUID anchor) {}

	/** @param accountId new account identifier
	 * @param temporaryPassword generated first-use credential
	 */
	public record DelegatedCredential(UUID accountId, String temporaryPassword) {
		/** @return diagnostics without the credential */
		@Override
		public String toString() {
			return "DelegatedCredential[accountId=" + accountId + "]";
		}
	}
}
