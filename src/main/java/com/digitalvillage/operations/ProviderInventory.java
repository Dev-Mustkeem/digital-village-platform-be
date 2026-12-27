package com.digitalvillage.operations;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.digitalvillage.asset.application.AssetRegistry;
import com.digitalvillage.asset.application.AssetRegistry.Asset;
import com.digitalvillage.geography.application.AssignedVillageDirectory;
import com.digitalvillage.geography.application.AssignedVillageDirectory.Village;
import com.digitalvillage.identityaccess.application.IntegrationKeys;
import com.digitalvillage.identityaccess.application.IntegrationKeys.Metadata;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.kpi.application.KpiReadings;
import com.digitalvillage.kpi.application.KpiReadings.Receipt;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory.Placement;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory.Revision;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verifies provider ownership before exposing service inventory and ingestion activity. */
@Service
@Transactional
public class ProviderInventory {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AssetRegistry assets;
	private final IntegrationKeys keys;
	private final VillageAssignmentDirectory assignments;
	private final AssignedVillageDirectory geography;
	private final KpiReadings readings;

	/** @param access Identity grant checks
	 * @param providers Provider activity checks
	 * @param catalog Catalog service inventory
	 * @param assets Asset Registry inventory
	 * @param keys integration key metadata
	 * @param assignments Village service assignment inventory
	 * @param geography Village metadata
	 * @param readings accepted ingestion receipts
	 */
	public ProviderInventory(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog, AssetRegistry assets,
			IntegrationKeys keys, VillageAssignmentDirectory assignments, AssignedVillageDirectory geography, KpiReadings readings) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.assets = assets;
		this.keys = keys;
		this.assignments = assignments;
		this.geography = geography;
		this.readings = readings;
	}

	/** @param target authenticated owner and provider scope
	 * @param page requested page
	 * @return provider's service revisions
	 */
	public Result<Page<Revision>> services(Target target, Pagination page) {
		return list(target, WritePermission.SERVICE_READ, page,
				() -> catalog.list(target.provider(), page.limit() + 1, page.offset()));
	}

	/** @param target authenticated owner and service scope
	 * @return matching service revision or a concealed lookup error
	 */
	public Result<Revision> service(Target target) {
		Outcome outcome = authorize(target, WritePermission.SERVICE_READ);
		if (outcome != Outcome.OK) {
			return new Result<>(outcome, null);
		}
		Revision revision = catalog.lockCurrentRevision(target.provider(), target.service());
		return revision == null ? new Result<>(Outcome.SERVICE_NOT_FOUND, null) : new Result<>(Outcome.OK, revision);
	}

	/** @param target authenticated owner and service scope
	 * @param page requested page
	 * @return registered assets
	 */
	public Result<Page<Asset>> assets(Target target, Pagination page) {
		return list(target, WritePermission.ASSET_READ, page,
				() -> assets.list(target.provider(), target.service(), page.limit() + 1, page.offset()));
	}

	/** @param target authenticated owner and service scope
	 * @param id requested asset UUID
	 * @return matching asset or a concealed lookup error
	 */
	public Result<Asset> asset(Target target, UUID id) {
		Outcome outcome = authorize(target, WritePermission.ASSET_READ);
		if (outcome != Outcome.OK) {
			return new Result<>(outcome, null);
		}
		Asset asset = assets.find(target.provider(), target.service(), id);
		return asset == null ? new Result<>(Outcome.ASSET_NOT_FOUND, null) : new Result<>(Outcome.OK, asset);
	}

	/** @param target authenticated owner and service scope
	 * @param page requested page
	 * @return integration credential metadata
	 */
	public Result<Page<Metadata>> keys(Target target, Pagination page) {
		return list(target, WritePermission.INTEGRATION_KEY_READ, page,
				() -> keys.list(target.provider(), target.service(), page.limit() + 1, page.offset()));
	}

	/** @param target authenticated owner and service scope
	 * @param page requested page
	 * @return recently accepted receipt metadata
	 */
	public Result<Page<Receipt>> receipts(Target target, Pagination page) {
		return list(target, WritePermission.KPI_RECEIPT_READ, page,
				() -> readings.recent(target.provider(), target.service(), page.limit() + 1, page.offset()));
	}

	/** @param target authenticated owner and service scope
	 * @param page requested page
	 * @return assigned Villages enriched with names and geography activity
	 */
	public Result<Page<AssignedVillage>> villages(Target target, Pagination page) {
		var result = list(target, WritePermission.SERVICE_READ, page,
				() -> assignments.list(target.service(), page.limit() + 1, page.offset()));
		if (result.outcome() != Outcome.OK) {
			return new Result<>(result.outcome(), null);
		}
		Page<Placement> placements = result.body();
		var names = geography.find(placements.items().stream().map(Placement::villageId).toList()).stream()
				.collect(Collectors.toMap(Village::id, Function.identity()));
		var items = placements.items().stream().map(placement -> {
			Village village = names.get(placement.villageId());
			return new AssignedVillage(placement.id(), placement.villageId(), village == null ? null : village.code(),
					village == null ? null : village.name(), placement.revisionId(), placement.status(),
					"ACTIVE".equals(placement.status()) && placement.ancestorsActive() && village != null && village.pathActive());
		}).toList();
		return new Result<>(Outcome.OK, new Page<>(items, page.limit(), page.offset(), placements.hasNext()));
	}

	/** @param <T> inventory item type
	 * @param target authenticated scope
	 * @param permission required grant
	 * @param page requested pagination
	 * @param fetch authorized domain query with one lookahead row
	 * @return bounded inventory page or a concealed lookup error
	 */
	private <T> Result<Page<T>> list(Target target, WritePermission permission, Pagination page, Supplier<List<T>> fetch) {
		Outcome outcome = authorize(target, permission);
		if (outcome != Outcome.OK) {
			return new Result<>(outcome, null);
		}
		List<T> rows = fetch.get();
		List<T> items = List.copyOf(rows.subList(0, Math.min(rows.size(), page.limit())));
		return new Result<>(Outcome.OK, new Page<>(items, page.limit(), page.offset(), rows.size() > page.limit()));
	}

	/** @param target route and authenticated owner
	 * @param permission required live grant
	 * @return scope outcome for the active provider and any selected service
	 */
	private Outcome authorize(Target target, WritePermission permission) {
		if (!access.lockOwnerGrant(target.actor(), target.provider(), permission) || !providers.lockActive(target.provider())) {
			return Outcome.PROVIDER_NOT_FOUND;
		}
		return target.service() == null || catalog.lockService(target.provider(), target.service())
				? Outcome.OK : Outcome.SERVICE_NOT_FOUND;
	}

	/** Safe inventory lookup outcomes. */
	public enum Outcome { OK, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, ASSET_NOT_FOUND }

	/** @param actor authenticated provider owner
	 * @param provider provider UUID
	 * @param service optional service UUID for service-level reads
	 */
	public record Target(UUID actor, UUID provider, UUID service) {}

	/** @param limit page size
	 * @param offset number of items to skip
	 */
	public record Pagination(int limit, int offset) {}

	/** @param <T> inventory item type
	 * @param items returned page
	 * @param limit requested page size
	 * @param offset requested offset
	 * @param hasNext whether a following page exists
	 */
	public record Page<T>(List<T> items, int limit, int offset, boolean hasNext) {}

	/** @param <T> response type
	 * @param outcome lookup outcome
	 * @param body successful response
	 */
	public record Result<T>(Outcome outcome, T body) {}

	/** @param id Village assignment UUID
	 * @param villageId Village UUID for asset registration
	 * @param villageCode Village code
	 * @param villageName Village display name
	 * @param revisionId pinned service revision UUID
	 * @param status Village assignment status
	 * @param activeCoverage whether the assignment and geography paths are active
	 */
	public record AssignedVillage(UUID id, UUID villageId, String villageCode, String villageName, UUID revisionId,
			String status, boolean activeCoverage) {}
}
