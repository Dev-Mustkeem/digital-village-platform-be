package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.geography.infrastructure.GeographyReader.Level;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning.DelegatedCredential;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning.Delegation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates immediate-child administrator delegation across module contracts. */
@Service
public class AdministratorDelegation {
	private final AdministratorProvisioning identity;
	private final AdministratorDelegationTargets geography;

	/** @param identity administrator account and grant contract
	 * @param geography active geography scope contract
	 */
	public AdministratorDelegation(AdministratorProvisioning identity, AdministratorDelegationTargets geography) {
		this.identity = identity;
		this.geography = geography;
	}

	/**
	 * @param step approved parent-to-child delegation
	 * @param actor authenticated parent administrator
	 * @param target target geography identifier
	 * @param email normalized email of the prospective administrator
	 * @param role role explicitly requested by the caller
	 * @param correlationId request audit reference
	 * @return delegation outcome and, on success, the new account credential
	 */
	@Transactional
	public Result provision(Delegation step, UUID actor, UUID target, String email, String role, String correlationId) {
		if (!step.targetRole().equals(role)) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		var parents = identity.lockDelegatingGrants(actor, step);
		if (parents.isEmpty()) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		if (!geography.lockActiveTarget(Level.valueOf(step.targetScope().name()), target, parents.orElseThrow())) {
			return new Result(Outcome.TARGET_NOT_FOUND, null);
		}
		var credential = identity.provisionDelegatedAdmin(email, target, actor, step, correlationId);
		return credential == null ? new Result(Outcome.EMAIL_CONFLICT, null) : new Result(Outcome.CREATED, credential);
	}

	/** Possible outcomes of administrator delegation. */
	public enum Outcome { CREATED, FORBIDDEN, TARGET_NOT_FOUND, EMAIL_CONFLICT }

	/** @param outcome delegation result
	 * @param credential first-use credential on success
	 */
	public record Result(Outcome outcome, DelegatedCredential credential) {}
}
