package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.identityaccess.application.IntegrationKeys;
import com.digitalvillage.identityaccess.application.IntegrationKeys.Issued;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Authorizes credential management through live provider owner grants. */
@Service
@Transactional
public class IntegrationKeyManagement {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final IntegrationKeys keys;

	/** @param access Identity grants
	 * @param providers Provider lifecycle contract
	 * @param catalog Catalog ownership contract
	 * @param keys integration credential persistence
	 */
	public IntegrationKeyManagement(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			IntegrationKeys keys) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.keys = keys;
	}

	/** @param owner authenticated actor and service route
	 * @param name credential label
	 * @param days validity in days
	 * @param correlationId request audit reference
	 * @return issued credential or a safe failure
	 */
	public Result create(Target owner, String name, int days, String correlationId) {
		Outcome eligibility = authorize(owner);
		return eligibility == Outcome.OK
				? new Result(Outcome.OK, keys.issue(owner.provider(), owner.service(), name, days, owner.actor(), correlationId))
				: new Result(eligibility, null);
	}

	/** @param owner authenticated actor and service route
	 * @param id public key identifier
	 * @param reason audit justification
	 * @param correlationId request audit reference
	 * @return safe revocation outcome
	 */
	public Outcome revoke(Target owner, UUID id, String reason, String correlationId) {
		Outcome eligibility = authorize(owner);
		if (eligibility != Outcome.OK) {
			return eligibility;
		}
		return keys.revoke(owner.provider(), owner.service(), id, owner.actor(), reason, correlationId)
				? Outcome.OK : Outcome.KEY_NOT_FOUND;
	}

	/** @param owner authenticated actor and service route
	 * @return owner and service eligibility
	 */
	private Outcome authorize(Target owner) {
		if (!access.lockOwnerGrant(owner.actor(), owner.provider(), WritePermission.INTEGRATION_KEY_MANAGE)
				|| !providers.lockActive(owner.provider())) {
			return Outcome.PROVIDER_NOT_FOUND;
		}
		return catalog.lockService(owner.provider(), owner.service()) ? Outcome.OK : Outcome.SERVICE_NOT_FOUND;
	}

	/** Supported credential management results. */
	public enum Outcome { OK, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, KEY_NOT_FOUND }

	/** @param actor authenticated account
	 * @param provider owning provider
	 * @param service requested service
	 */
	public record Target(UUID actor, UUID provider, UUID service) {}

	/** @param outcome issuance result
	 * @param issued credential returned only on success
	 */
	public record Result(Outcome outcome, Issued issued) {}
}
