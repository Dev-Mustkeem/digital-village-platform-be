package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.ScopedAssignment;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.TalukaAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory.VillageAssignment;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates scope and active ancestor checks for a Village assignment. */
@Service
public class VillageServiceAssignment {
	private final ProviderAccess access;
	private final AdministratorDelegationTargets geography;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final TalukaAssignmentDirectory talukas;
	private final VillageAssignmentDirectory villages;

	/** @param access Identity grant contract
	 * @param geography Village ancestry contract
	 * @param providers provider eligibility contract
	 * @param catalog service identity contract
	 * @param talukas Taluka assignment contract
	 * @param villages Village assignment persistence
	 */
	public VillageServiceAssignment(ProviderAccess access, AdministratorDelegationTargets geography,
			ProviderDirectory providers, CatalogDirectory catalog, TalukaAssignmentDirectory talukas,
			VillageAssignmentDirectory villages) {
		this.access = access;
		this.geography = geography;
		this.providers = providers;
		this.catalog = catalog;
		this.talukas = talukas;
		this.villages = villages;
	}

	/** @param actor authenticated executor
	 * @param provider Provider UUID from the route
	 * @param service service UUID from the route
	 * @param village requested Village UUID
	 * @param correlationId request audit reference
	 * @return created Village assignment or safe failure outcome
	 */
	@Transactional
	public Result assign(UUID actor, UUID provider, UUID service, UUID village, String correlationId) {
		var eligibleTalukas = access.lockAssignmentGrants(actor, ScopedAssignment.VILLAGE);
		if (eligibleTalukas.isEmpty()) {
			return new Result(Outcome.FORBIDDEN, null);
		}
		UUID taluka = geography.lockActiveVillageParent(village, eligibleTalukas);
		if (taluka == null) {
			return new Result(Outcome.VILLAGE_NOT_FOUND, null);
		}
		if (!providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		if (!catalog.lockService(provider, service)) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		var parent = talukas.lockActiveParent(service, taluka);
		if (parent == null) {
			return new Result(Outcome.ACTIVE_PARENT_REQUIRED, null);
		}
		var assignment = villages.assign(parent, village, actor, correlationId);
		return assignment == null ? new Result(Outcome.ASSIGNMENT_CONFLICT, null) : new Result(Outcome.OK, assignment);
	}

	/** Village assignment result codes. */
	public enum Outcome { OK, FORBIDDEN, VILLAGE_NOT_FOUND, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND,
		ACTIVE_PARENT_REQUIRED, ASSIGNMENT_CONFLICT }

	/** @param outcome business outcome
	 * @param assignment created Village assignment on success
	 */
	public record Result(Outcome outcome, VillageAssignment assignment) {}
}
