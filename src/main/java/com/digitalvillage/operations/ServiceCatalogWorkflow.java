package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory.Revision;
import com.digitalvillage.servicecatalog.application.CatalogDirectory.Transition;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Identity authorization, Provider eligibility, and Catalog mutations. */
@Service
public class ServiceCatalogWorkflow {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;

	/** @param access Identity authorization contract
	 * @param providers Provider lifecycle contract
	 * @param catalog Catalog persistence and transition contract
	 */
	public ServiceCatalogWorkflow(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
	}

	/** @param actor authenticated provider owner
	 * @param provider target provider ID
	 * @param code normalized service code
	 * @param name revision display name
	 * @param description optional revision description
	 * @param correlationId audit reference
	 * @return created draft or a safe conflict or scope failure
	 */
	@Transactional
	public Result create(UUID actor, UUID provider, String code, String name, String description, String correlationId) {
		if (!access.lockOwnerGrant(actor, provider, WritePermission.SERVICE_CREATE) || !providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		Revision revision = catalog.draft(provider, code, name, description, actor, correlationId);
		return revision == null ? new Result(Outcome.CODE_CONFLICT, null) : new Result(Outcome.OK, revision);
	}

	/** @param actor authenticated executor
	 * @param provider route provider ID
	 * @param service requested service ID
	 * @param transition permitted workflow action
	 * @param correlationId audit reference
	 * @return updated revision or a safe workflow failure
	 */
	@Transactional
	public Result transition(UUID actor, UUID provider, UUID service, Transition transition, String correlationId) {
		if (transition == Transition.APPROVE && !access.lockGlobalGrant(actor, WritePermission.SERVICE_APPROVE)) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		if ((transition == Transition.SUBMIT && !access.lockOwnerGrant(actor, provider, WritePermission.SERVICE_SUBMIT))
				|| !providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		var result = catalog.transition(provider, service, transition, actor, correlationId);
		return switch (result.outcome()) {
			case OK -> new Result(Outcome.OK, result.revision());
			case NOT_FOUND -> new Result(Outcome.SERVICE_NOT_FOUND, null);
			case STATE_CONFLICT -> new Result(Outcome.STATE_CONFLICT, null);
		};
	}

	/** Outcomes exposed by Catalog coordination. */
	public enum Outcome { OK, FORBIDDEN, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, CODE_CONFLICT, STATE_CONFLICT }

	/** @param outcome workflow outcome
	 * @param revision revised projection on success
	 */
	public record Result(Outcome outcome, Revision revision) {}
}
