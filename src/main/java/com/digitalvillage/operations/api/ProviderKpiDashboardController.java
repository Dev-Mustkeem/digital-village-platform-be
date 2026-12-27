package com.digitalvillage.operations.api;

import java.util.List;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.ProviderKpiDashboard;
import com.digitalvillage.shared.error.ApiErrorFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Serves the scoped provider dashboard for one registered asset. */
@RestController
public class ProviderKpiDashboardController {
	private final ProviderKpiDashboard dashboard;
	private final ApiErrorFactory errors;

	/** @param dashboard provider dashboard workflow
	 * @param errors standard API error factory
	 */
	public ProviderKpiDashboardController(ProviderKpiDashboard dashboard, ApiErrorFactory errors) {
		this.dashboard = dashboard;
		this.errors = errors;
	}

	/** @param providerId provider UUID
	 * @param serviceId service UUID
	 * @param assetId registered asset UUID
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return scoped latest readings or a safe error
	 */
	@GetMapping("/api/v1/providers/{providerId}/services/{serviceId}/assets/{assetId}/kpi-readings/latest")
	public ResponseEntity<?> latest(@PathVariable String providerId, @PathVariable String serviceId,
			@PathVariable String assetId, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = uuid(providerId);
		UUID service = uuid(serviceId);
		UUID asset = uuid(assetId);
		if (provider == null || service == null || asset == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_DASHBOARD_IDENTIFIER",
					"Provide valid provider, service and asset UUIDs");
		}
		var result = dashboard.latest(principal.accountId(), provider, service, asset);
		return switch (result.outcome()) {
			case OK -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.snapshot());
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ASSET_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "ASSET_NOT_FOUND", "Asset not found");
		};
	}

	/** @param text submitted path value
	 * @return canonical UUID or null
	 */
	private UUID uuid(String text) {
		try {
			UUID id = UUID.fromString(text);
			return id.toString().equalsIgnoreCase(text) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param request current HTTP request
	 * @param status HTTP error status
	 * @param code stable error code
	 * @param message safe diagnostic text
	 * @return standard API error
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}
}
