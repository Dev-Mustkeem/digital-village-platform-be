package com.digitalvillage.identityaccess.application;

import java.util.UUID;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolves current Provider permissions from explicit Identity grants. */
@Component
public class ProviderAccess {
	private static final String GLOBAL_GRANT = """
			SELECT a.id FROM account a
			JOIN access_grant g ON g.account_id = a.id
			JOIN role_permission p ON p.role_code = g.role_code
			WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required
			  AND g.role_code = 'super_admin' AND g.scope_kind = 'GLOBAL' AND p.permission_code = ?
			""";
	private static final String OWNER_GRANT = """
			SELECT g.provider_id FROM provider_access_grant g
			JOIN account a ON a.id = g.account_id JOIN role_permission p ON p.role_code = g.role_code
			WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required
			  AND g.provider_id = ? AND g.role_code = 'service_owner' AND p.permission_code = ?
			""";

	private final JdbcTemplate jdbc;

	/** @param jdbc Identity persistence */
	public ProviderAccess(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param actor authenticated account
	 * @param permission required write permission
	 * @return whether the global grant exists and was locked for the current transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockGlobalGrant(UUID actor, WritePermission permission) {
		return Boolean.TRUE.equals(jdbc.query(GLOBAL_GRANT + " FOR SHARE OF a, g, p", rows -> {
			return rows.next();
		}, actor, permission.code));
	}

	/** @param actor authenticated account
	 * @param provider requested provider
	 * @param permission required write permission
	 * @return whether the exact owner grant exists and was locked through this transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockOwnerGrant(UUID actor, UUID provider, WritePermission permission) {
		return Boolean.TRUE.equals(jdbc.query(OWNER_GRANT + " FOR SHARE OF a, g, p", rows -> {
			return rows.next();
		}, actor, provider, permission.code));
	}

	/** @param actor authenticated account
	 * @param assignment requested assignment level
	 * @return scope anchors on explicit grants carrying the matching assignment permission
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<UUID> lockAssignmentGrants(UUID actor, ScopedAssignment assignment) {
		return jdbc.query("""
				SELECT COALESCE(g.state_id, g.district_id, g.taluka_id) AS anchor FROM account a
				JOIN access_grant g ON g.account_id = a.id
				JOIN role_permission p ON p.role_code = g.role_code
				WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required
				  AND g.role_code = ? AND g.scope_kind = ? AND p.permission_code = ?
				FOR SHARE OF a, g, p
				""", (rows, index) -> rows.getObject("anchor", UUID.class),
				actor, assignment.role, assignment.scope, assignment.permission);
	}

	/** @param actor authenticated account
	 * @param provider requested provider
	 * @return authorized level of visibility
	 */
	public Visibility visibility(UUID actor, UUID provider) {
		Boolean global = jdbc.query(GLOBAL_GRANT, rows -> {
			return rows.next();
		}, actor, "provider.read");
		if (Boolean.TRUE.equals(global)) {
			return Visibility.ALL_STATES;
		}
		Boolean owner = jdbc.query(OWNER_GRANT, rows -> {
					return rows.next();
				}, actor, provider, "provider.read");
		return Boolean.TRUE.equals(owner) ? Visibility.ACTIVE_ONLY : Visibility.NONE;
	}

	/** Explicit permissions for provider and administrative operations. */
	public enum WritePermission {
		ONBOARD("provider.onboard"), ACTIVATE("provider.activate"), SERVICE_CREATE("service.create"),
		SERVICE_SUBMIT("service.submit"), SERVICE_APPROVE("service.approve"),
		SERVICE_ASSIGN_STATE("service.assign.state"), ASSET_CREATE("asset.create"),
		KPI_DEFINITION_READ("kpi.definition.read"), KPI_DEFINITION_WRITE("kpi.definition.write"),
		KPI_DEFINITION_APPROVE("kpi.definition.approve"), INTEGRATION_KEY_MANAGE("integration.key.manage"),
		KPI_READ_LATEST("kpi.read.latest"), SERVICE_READ("service.read"), ASSET_READ("asset.read"),
		INTEGRATION_KEY_READ("integration.key.read"), KPI_RECEIPT_READ("kpi.receipt.read"),
		CITIZEN_SERVICE_PUBLISH("citizen.service.publish"), APPOINTMENT_SLOT_CREATE("appointment.slot.create");

		private final String code;

		/** @param code persisted Identity permission code */
		WritePermission(String code) {
			this.code = code;
		}
	}

	/** Exact role, scope and permission required for a delegated service assignment. */
	public enum ScopedAssignment {
		DISTRICT("state_admin", "STATE", "service.assign.district"),
		TALUKA("district_admin", "DISTRICT", "service.assign.taluka"),
		VILLAGE("taluka_admin", "TALUKA", "service.assign.village");

		private final String role;
		private final String scope;
		private final String permission;

		/** @param role required role code
		 * @param scope required grant scope kind
		 * @param permission required permission code
		 */
		ScopedAssignment(String role, String scope, String permission) {
			this.role = role;
			this.scope = scope;
			this.permission = permission;
		}
	}

	/** Visibility options passed to the Provider application layer. */
	public enum Visibility { NONE, ACTIVE_ONLY, ALL_STATES }
}
