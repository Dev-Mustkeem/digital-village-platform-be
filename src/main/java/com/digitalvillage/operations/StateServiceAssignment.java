package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.StateAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.StateAssignmentDirectory.Assignment;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory.Status;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verifies authorization and module prerequisites before persisting a State assignment. */
@Service
public class StateServiceAssignment {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AdministratorDelegationTargets geography;
	private final StateAssignmentDirectory assignments;

	/** @param access Identity authorization contract
	 * @param providers Provider lifecycle contract
	 * @param catalog Catalog revision contract
	 * @param geography State eligibility contract
	 * @param assignments State assignment persistence and audit contract
	 */
	public StateServiceAssignment(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			AdministratorDelegationTargets geography, StateAssignmentDirectory assignments) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.geography = geography;
		this.assignments = assignments;
	}

	/** @param actor authenticated executor
	 * @param provider Provider ID from the route
	 * @param service service ID from the route
	 * @param state desired State ID
	 * @param correlationId request audit reference
	 * @return active assignment or safe failure reason
	 */
	@Transactional
	public Result assign(UUID actor, UUID provider, UUID service, UUID state, String correlationId) {
		if (!access.lockGlobalGrant(actor, WritePermission.SERVICE_ASSIGN_STATE)) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		if (!providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		var revision = catalog.lockCurrentRevision(provider, service);
		if (revision == null) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		if (revision.status() != Status.APPROVED) {
			return new Result(Outcome.SERVICE_NOT_APPROVED, null);
		}
		Boolean active = geography.lockStateActivity(state);
		if (active == null) {
			return new Result(Outcome.STATE_NOT_FOUND, null);
		}
		if (!active) {
			return new Result(Outcome.STATE_INACTIVE, null);
		}
		var assignment = assignments.assign(service, revision.revisionId(), state, actor, correlationId);
		return assignment == null ? new Result(Outcome.ASSIGNMENT_CONFLICT, null) : new Result(Outcome.OK, assignment);
	}

	/** State assignment outcomes. */
	public enum Outcome {
		OK, FORBIDDEN, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, SERVICE_NOT_APPROVED, STATE_NOT_FOUND, STATE_INACTIVE,
		ASSIGNMENT_CONFLICT
	}

	/** @param outcome business result
	 * @param assignment created assignment when successful
	 */
	public record Result(Outcome outcome, Assignment assignment) {}
}
