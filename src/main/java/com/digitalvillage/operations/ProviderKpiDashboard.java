package com.digitalvillage.operations;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.digitalvillage.asset.application.AssetRegistry;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.kpi.application.KpiReadings;
import com.digitalvillage.kpi.application.KpiReadings.LatestReading;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves provider-owned asset scope before reading accepted KPI history. */
@Service
public class ProviderKpiDashboard {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AssetRegistry assets;
	private final KpiReadings readings;

	/** @param access Identity grant checks
	 * @param providers active Provider lookup
	 * @param catalog service ownership lookup
	 * @param assets active asset lookup
	 * @param readings accepted KPI readings
	 */
	public ProviderKpiDashboard(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			AssetRegistry assets, KpiReadings readings) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.assets = assets;
		this.readings = readings;
	}

	/** @param actor authenticated provider owner
	 * @param provider provider UUID in the route
	 * @param service service UUID in the route
	 * @param asset asset UUID in the route
	 * @return latest reading snapshot or a concealed scope failure
	 */
	@Transactional
	public Result latest(UUID actor, UUID provider, UUID service, UUID asset) {
		if (!access.lockOwnerGrant(actor, provider, WritePermission.KPI_READ_LATEST) || !providers.lockActive(provider)) {
			return new Result(Outcome.PROVIDER_NOT_FOUND, null);
		}
		if (!catalog.lockService(provider, service)) {
			return new Result(Outcome.SERVICE_NOT_FOUND, null);
		}
		String code = assets.lockActiveCode(provider, service, asset);
		if (code == null) {
			return new Result(Outcome.ASSET_NOT_FOUND, null);
		}
		Instant now = readings.now();
		Instant from = now.minus(Duration.ofDays(30));
		Instant through = now.plus(Duration.ofMinutes(5));
		return new Result(Outcome.OK, new Snapshot(asset, code, from, through,
				readings.latest(provider, service, asset, from, through)));
	}

	/** Dashboard lookup outcomes. */
	public enum Outcome { OK, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, ASSET_NOT_FOUND }

	/** @param outcome lookup outcome
	 * @param snapshot successful dashboard response
	 */
	public record Result(Outcome outcome, Snapshot snapshot) {}

	/** @param assetId requested asset UUID
	 * @param externalAssetCode provider's registered asset code
	 * @param windowStart inclusive observation lower bound
	 * @param windowEnd inclusive observation upper bound, including forward clock tolerance
	 * @param items one latest reading per KPI found in the window
	 */
	public record Snapshot(UUID assetId, String externalAssetCode, Instant windowStart, Instant windowEnd,
			List<LatestReading> items) {}
}
