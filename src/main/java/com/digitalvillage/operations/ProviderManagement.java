package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.identityaccess.application.AdministratorProvisioning;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning.DelegatedCredential;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.Visibility;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.provider.application.ProviderDirectory.Profile;
import com.digitalvillage.provider.application.ProviderDirectory.Registration;
import com.digitalvillage.provider.application.ProviderDirectory.Status;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Provider lifecycle with Identity authorization and owner provisioning. */
@Service
public class ProviderManagement {
	private final ProviderAccess access;
	private final AdministratorProvisioning identity;
	private final ProviderDirectory providers;

	/** @param access Identity authorization contract
	 * @param identity owner provisioning contract
	 * @param providers Provider profile and lifecycle contract
	 */
	public ProviderManagement(ProviderAccess access, AdministratorProvisioning identity, ProviderDirectory providers) {
		this.access = access;
		this.identity = identity;
		this.providers = providers;
	}

	/** @param actor authenticated administrator
	 * @param registration validated provider data
	 * @param correlationId audit reference
	 * @return pending profile or authorization or conflict outcome
	 */
	@Transactional
	public Result<Profile> onboard(UUID actor, Registration registration, String correlationId) {
		if (!access.lockGlobalGrant(actor, WritePermission.ONBOARD)) {
			return new Result<>(Outcome.FORBIDDEN, null);
		}
		Profile profile = providers.onboard(registration, actor, correlationId);
		return profile == null ? new Result<>(Outcome.REGISTRATION_CONFLICT, null) : new Result<>(Outcome.OK, profile);
	}

	/** @param actor verifying administrator
	 * @param provider provider to activate
	 * @param correlationId audit reference
	 * @return activated owner credentials or a safe business outcome
	 */
	@Transactional
	public Result<Activation> activate(UUID actor, UUID provider, String correlationId) {
		if (!access.lockGlobalGrant(actor, WritePermission.ACTIVATE)) {
			return new Result<>(Outcome.FORBIDDEN, null);
		}
		Profile profile = providers.lock(provider);
		if (profile == null) {
			return new Result<>(Outcome.NOT_FOUND, null);
		}
		if (profile.status() != Status.PENDING_VERIFICATION) {
			return new Result<>(Outcome.STATE_CONFLICT, null);
		}
		DelegatedCredential owner = identity.provisionProviderOwner(profile.ownerEmail(), provider, actor, correlationId);
		if (owner == null) {
			return new Result<>(Outcome.OWNER_CONFLICT, null);
		}
		providers.activate(provider, actor, owner.accountId(), correlationId);
		return new Result<>(Outcome.OK, new Activation(provider, profile.ownerEmail(), owner));
	}

	/** @param actor authenticated account
	 * @param provider requested provider ID
	 * @return scoped profile or null for every concealed case
	 */
	@Transactional(readOnly = true)
	public Profile read(UUID actor, UUID provider) {
		Visibility visibility = access.visibility(actor, provider);
		return visibility == Visibility.NONE ? null : providers.find(provider, visibility == Visibility.ALL_STATES);
	}

	/** Outcomes of provider onboarding and activation. */
	public enum Outcome { OK, FORBIDDEN, NOT_FOUND, REGISTRATION_CONFLICT, STATE_CONFLICT, OWNER_CONFLICT }

	/** @param outcome business outcome
	 * @param value response on success
	 * @param <T> response type
	 */
	public record Result<T>(Outcome outcome, T value) {}

	/** @param providerId activated provider ID
	 * @param ownerEmail provisioned owner's login
	 * @param owner one-time Identity credential
	 */
	public record Activation(UUID providerId, String ownerEmail, DelegatedCredential owner) {}
}
