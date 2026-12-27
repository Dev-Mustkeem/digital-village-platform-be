package com.digitalvillage.operations;

import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;

import com.digitalvillage.asset.application.AssetRegistry;
import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.IntegrationKeys;
import com.digitalvillage.identityaccess.application.IntegrationKeys.Scope;
import com.digitalvillage.kpi.application.KpiDefinitions;
import com.digitalvillage.kpi.application.KpiObservation.Input;
import com.digitalvillage.kpi.application.KpiReadings;
import com.digitalvillage.kpi.application.KpiReadings.Accepted;
import com.digitalvillage.kpi.application.KpiReadings.Origin;
import com.digitalvillage.kpi.application.KpiReadings.Reading;
import com.digitalvillage.kpi.application.KpiReadings.Receipt;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.VillageAssignmentDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates credential admission, active coverage and transactional ingestion. */
@Service
@Transactional
public class KpiIngestion {
	private final IntegrationKeys keys;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AssetRegistry assets;
	private final AdministratorDelegationTargets geography;
	private final VillageAssignmentDirectory assignments;
	private final KpiDefinitions definitions;
	private final KpiReadings readings;

	/** @param keys integration credential contract
	 * @param providers Provider lifecycle checks
	 * @param catalog service ownership and revision checks
	 * @param assets active asset lookup
	 * @param geography active geography checks
	 * @param assignments active Village coverage checks
	 * @param definitions effective KPI schema lookup
	 * @param readings admission, receipt and reading persistence
	 */
	public KpiIngestion(IntegrationKeys keys, ProviderDirectory providers, CatalogDirectory catalog, AssetRegistry assets,
			AdministratorDelegationTargets geography, VillageAssignmentDirectory assignments, KpiDefinitions definitions,
			KpiReadings readings) {
		this.keys = keys;
		this.providers = providers;
		this.catalog = catalog;
		this.assets = assets;
		this.geography = geography;
		this.assignments = assignments;
		this.definitions = definitions;
		this.readings = readings;
	}

	/** @param authorization inbound API-key header
	 * @param serviceCode service code named by the integration route
	 * @return admitted scope or safe authentication or rate outcome
	 */
	public Admission admit(String authorization, String serviceCode) {
		Scope scope = keys.authenticate(authorization);
		if (scope == null || !providers.lockActive(scope.providerId())
				|| !catalog.lockServiceCode(scope.providerId(), scope.serviceId(), serviceCode.toUpperCase(Locale.ROOT))) {
			return new Admission(Outcome.UNAUTHORIZED, null);
		}
		if (!readings.admit(scope.providerId(), scope.serviceId())) {
			return new Admission(Outcome.RATE_LIMITED, null);
		}
		return keys.markUsed(scope) ? new Admission(Outcome.OK, scope) : new Admission(Outcome.UNAUTHORIZED, null);
	}

	/** @param scope scope authenticated and rate-admitted by the integration route
	 * @param input parsed and size-bounded observation
	 * @param correlationId current request correlation identifier
	 * @return original or newly committed acceptance, or a safe failure
	 */
	public Result accept(Scope scope, Input input, String correlationId) {
		if (!current(scope)) {
			return failure(Outcome.UNAUTHORIZED);
		}
		var prior = readings.replay(scope.providerId(), scope.serviceId(), input.idempotencyKey());
		if (prior != null) {
			return replay(prior, input);
		}
		var now = readings.now();
		if (input.recordedAt().isBefore(now.minus(Duration.ofDays(7)))
				|| input.recordedAt().isAfter(now.plus(Duration.ofMinutes(5)))) {
			return failure(Outcome.TIMESTAMP_OUTSIDE_WINDOW);
		}
		var asset = assets.lockActive(scope.providerId(), scope.serviceId(), input.assetCode());
		if (asset == null) {
			return failure(Outcome.ASSET_NOT_FOUND);
		}
		var coverage = assignments.lockActiveCoverage(scope.serviceId(), asset.villageId());
		if (coverage == null || !geography.lockActiveVillage(asset.villageId())
				|| !catalog.lockApprovedRevision(scope.serviceId(), coverage.revisionId())) {
			return failure(Outcome.ACTIVE_COVERAGE_REQUIRED);
		}

		var schema = definitions.effectiveVersions(scope.serviceId(), input.recordedAt());
		var remaining = new HashSet<>(input.values().keySet());
		var values = new ArrayList<Reading>(remaining.size());
		for (var version : schema) {
			var definition = version.schema();
			Object value = input.values().get(version.code());
			if (value == null) {
				if (definition.required()) {
					return failure(Outcome.REQUIRED_KPI_MISSING);
				}
				continue;
			}
			remaining.remove(version.code());
			if (!definition.acceptsValue(value)) {
				return failure(Outcome.INVALID_KPI_VALUE);
			}
			String unit = input.units().get(version.code());
			if (unit != null && !unit.equals(definition.unit())) {
				return failure(Outcome.KPI_UNIT_MISMATCH);
			}
			values.add(new Reading(version.id(), value, definition.unit()));
		}
		if (!remaining.isEmpty()) {
			return failure(Outcome.KPI_NOT_EFFECTIVE);
		}

		var origin = new Origin(scope.providerId(), scope.serviceId(), asset.id(), asset.villageId(), scope.keyId());
		var receipt = readings.store(origin, input, values, correlationId);
		return receipt != null ? new Result(Outcome.OK, receipt, false)
				: replay(readings.replay(scope.providerId(), scope.serviceId(), input.idempotencyKey()), input);
	}

	/** @param scope authenticated credential scope
	 * @param id receipt UUID
	 * @return acceptance found in scope or a safe failure
	 */
	public Result receipt(Scope scope, UUID id) {
		if (!current(scope)) {
			return failure(Outcome.UNAUTHORIZED);
		}
		var receipt = readings.find(scope.providerId(), scope.serviceId(), id);
		return receipt == null ? failure(Outcome.RECEIPT_NOT_FOUND) : new Result(Outcome.OK, receipt, false);
	}

	/** @param scope previously admitted credential scope
	 * @return whether Provider and credential are still valid for the operation
	 */
	private boolean current(Scope scope) {
		return providers.lockActive(scope.providerId()) && keys.lockCurrent(scope);
	}

	/** @param prior stored acceptance
	 * @param input candidate replay
	 * @return original receipt or payload conflict
	 */
	private Result replay(Accepted prior, Input input) {
		return prior != null && MessageDigest.isEqual(prior.fingerprint(), input.fingerprint())
				? new Result(Outcome.OK, prior.receipt(), true) : failure(Outcome.IDEMPOTENCY_CONFLICT);
	}

	/** @param outcome safe failure reason
	 * @return response without receipt */
	private Result failure(Outcome outcome) {
		return new Result(outcome, null, false);
	}

	/** Ingestion and admission outcomes. */
	public enum Outcome {
		OK, UNAUTHORIZED, RATE_LIMITED, TIMESTAMP_OUTSIDE_WINDOW, ASSET_NOT_FOUND, ACTIVE_COVERAGE_REQUIRED,
		REQUIRED_KPI_MISSING, INVALID_KPI_VALUE, KPI_UNIT_MISMATCH, KPI_NOT_EFFECTIVE, IDEMPOTENCY_CONFLICT, RECEIPT_NOT_FOUND
	}

	/** @param outcome admission result
	 * @param scope authenticated provider-service scope on success
	 */
	public record Admission(Outcome outcome, Scope scope) {}

	/** @param outcome acceptance or receipt lookup result
	 * @param receipt committed response
	 * @param replayed whether an existing acceptance was replayed
	 */
	public record Result(Outcome outcome, Receipt receipt, boolean replayed) {}
}
