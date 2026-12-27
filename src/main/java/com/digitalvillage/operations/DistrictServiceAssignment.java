package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.ScopedAssignment;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.DistrictAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.DistrictAssignmentDirectory.DistrictAssignment;
import com.digitalvillage.serviceassignment.application.StateAssignmentDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates scope and active parent checks for a new District assignment. */
@Service
public class DistrictServiceAssignment {
	private final ProviderAccess access;
	private final AdministratorDelegationTargets geography;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final StateAssignmentDirectory states;
	private final DistrictAssignmentDirectory districts;

	/** @param access Identity grant contract
	 * @param geography District ancestry contract
	 * @param providers provider eligibility contract
	 * @param catalog service identity contract
	 * @param states State assignment contract
	 * @param districts District assignment persistence
	 */
	public DistrictServiceAssignment(ProviderAccess access, AdministratorDelegationTargets geography,
			ProviderDirectory providers, CatalogDirectory catalog, StateAssignmentDirectory states,
			DistrictAssignmentDirectory districts) {
		this.access = access;
		this.geography = geography;
		this.providers = providers;
		this.catalog = catalog;
		this.states = states;
		this.districts = districts;
	}

	/** @param actor authenticated executor
	 * @param provider Provider UUID from the route
	 * @param service service UUID from the route
	 * @param district requested District UUID
	 * @param correlationId request audit reference
	 * @return created District assignment or safe failure outcome
	 */
	@Transactional
	public Result assign(UUID actor, UUID provider, UUID service, UUID district, String correlationId) {
		var eligibleStates = access.lockAssignmentGrants(actor, ScopedAssignment.DISTRICT);
		if (eligibleStates.isEmpty()) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		UUID state = geography.lockActiveDistrictParent(district, eligibleStates);
		if (state == null) {
			return new Result(Outcome.DISTRICT_NOT_FOUND, null);
		}
		if (!providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		if (!catalog.lockService(provider, service)) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		var parent = states.lockActiveParent(service, state);
		if (parent == null) {
			return new Result(Outcome.ACTIVE_PARENT_REQUIRED, null);
		}
		var assignment = districts.assign(parent, district, actor, correlationId);
		return assignment == null ? new Result(Outcome.ASSIGNMENT_CONFLICT, null) : new Result(Outcome.OK, assignment);
	}

	/** District assignment result codes. */
	public enum Outcome { OK, FORBIDDEN, DISTRICT_NOT_FOUND, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND,
		ACTIVE_PARENT_REQUIRED, ASSIGNMENT_CONFLICT }

	/** @param outcome business outcome
	 * @param assignment created District assignment on success
	 */
	public record Result(Outcome outcome, DistrictAssignment assignment) {}
}
