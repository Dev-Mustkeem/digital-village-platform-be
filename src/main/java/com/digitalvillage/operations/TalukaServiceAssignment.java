package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.ScopedAssignment;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.DistrictAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.TalukaAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.TalukaAssignmentDirectory.TalukaAssignment;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates scope and active ancestor checks for a Taluka assignment. */
@Service
public class TalukaServiceAssignment {
	private final ProviderAccess access;
	private final AdministratorDelegationTargets geography;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final DistrictAssignmentDirectory districts;
	private final TalukaAssignmentDirectory talukas;

	/** @param access Identity grant contract
	 * @param geography Taluka ancestry contract
	 * @param providers provider eligibility contract
	 * @param catalog service identity contract
	 * @param districts District assignment contract
	 * @param talukas Taluka assignment persistence
	 */
	public TalukaServiceAssignment(ProviderAccess access, AdministratorDelegationTargets geography,
			ProviderDirectory providers, CatalogDirectory catalog, DistrictAssignmentDirectory districts,
			TalukaAssignmentDirectory talukas) {
		this.access = access;
		this.geography = geography;
		this.providers = providers;
		this.catalog = catalog;
		this.districts = districts;
		this.talukas = talukas;
	}

	/** @param actor authenticated executor
	 * @param provider Provider UUID from the route
	 * @param service service UUID from the route
	 * @param taluka requested Taluka UUID
	 * @param correlationId request audit reference
	 * @return created Taluka assignment or safe failure outcome
	 */
	@Transactional
	public Result assign(UUID actor, UUID provider, UUID service, UUID taluka, String correlationId) {
		var eligibleDistricts = access.lockAssignmentGrants(actor, ScopedAssignment.TALUKA);
		if (eligibleDistricts.isEmpty()) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		UUID district = geography.lockActiveTalukaParent(taluka, eligibleDistricts);
		if (district == null) {
			return new Result(Outcome.TALUKA_NOT_FOUND, null);
		}
		if (!providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		if (!catalog.lockService(provider, service)) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		var parent = districts.lockActiveParent(service, district);
		if (parent == null) {
			return new Result(Outcome.ACTIVE_PARENT_REQUIRED, null);
		}
		var assignment = talukas.assign(parent, taluka, actor, correlationId);
		return assignment == null ? new Result(Outcome.ASSIGNMENT_CONFLICT, null) : new Result(Outcome.OK, assignment);
	}

	/** Taluka assignment result codes. */
	public enum Outcome { OK, FORBIDDEN, TALUKA_NOT_FOUND, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND,
		ACTIVE_PARENT_REQUIRED, ASSIGNMENT_CONFLICT }

	/** @param outcome business outcome
	 * @param assignment created Taluka assignment on success
	 */
	public record Result(Outcome outcome, TalukaAssignment assignment) {}
}
