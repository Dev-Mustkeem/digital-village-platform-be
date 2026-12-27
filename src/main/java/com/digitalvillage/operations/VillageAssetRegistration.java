package com.digitalvillage.operations;

import java.util.UUID;

import com.digitalvillage.asset.application.AssetRegistry;
import com.digitalvillage.asset.application.AssetRegistry.Asset;
import com.digitalvillage.asset.application.AssetRegistry.Placement;
import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates ownership, active coverage and transactional Village asset registration. */
@Service
public class VillageAssetRegistration {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AdministratorDelegationTargets geography;
	private final VillageAssignmentDirectory assignments;
	private final AssetRegistry assets;

	/** @param access provider owner grants
	 * @param providers provider eligibility
	 * @param catalog service ownership and approved revision checks
	 * @param geography Village geography eligibility
	 * @param assignments active service coverage
	 * @param assets Asset Registry persistence
	 */
	public VillageAssetRegistration(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			AdministratorDelegationTargets geography, VillageAssignmentDirectory assignments, AssetRegistry assets) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.geography = geography;
		this.assignments = assignments;
		this.assets = assets;
	}

	/** @param actor authenticated executing provider owner
	 * @param provider provider UUID from the route
	 * @param service service UUID from the route
	 * @param placement submitted asset details with its explicit Village
	 * @param correlationId request audit reference
	 * @return registered asset or its safe failure outcome
	 */
	@Transactional
	public Result register(UUID actor, UUID provider, UUID service, Placement placement, String correlationId) {
		if (!access.lockOwnerGrant(actor, provider, WritePermission.ASSET_CREATE) || !providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		if (!catalog.lockService(provider, service)) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		var coverage = assignments.lockActiveCoverage(service, placement.villageId());
		if (coverage == null || !geography.lockActiveVillage(placement.villageId())
				|| !catalog.lockApprovedRevision(service, coverage.revisionId())) {
			return new Result(Outcome.ACTIVE_COVERAGE_REQUIRED, null);
		}
		var asset = assets.register(provider, service, placement, coverage.assignmentId(), actor, correlationId);
		return asset == null ? new Result(Outcome.CODE_CONFLICT, null) : new Result(Outcome.OK, asset);
	}

	/** Asset registration business outcomes. */
	public enum Outcome { OK, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, ACTIVE_COVERAGE_REQUIRED, CODE_CONFLICT }

	/** @param outcome registration result
	 * @param asset registered asset on success
	 */
	public record Result(Outcome outcome, Asset asset) {}
}
