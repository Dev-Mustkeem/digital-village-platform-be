package com.digitalvillage.operations.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.ProviderInventory;
import com.digitalvillage.operations.ProviderInventory.Pagination;
import com.digitalvillage.operations.ProviderInventory.Result;
import com.digitalvillage.operations.ProviderInventory.Target;
import com.digitalvillage.shared.error.ApiErrorFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes the provider owner's inventory and recent ingestion activity. */
@RestController
@RequestMapping("/api/v1/providers/{providerId}/services")
public class ProviderInventoryController {
	private final ProviderInventory inventory;
	private final ApiErrorFactory errors;

	/** @param inventory scoped inventory operations
	 * @param errors standard API error factory
	 */
	public ProviderInventoryController(ProviderInventory inventory, ApiErrorFactory errors) {
		this.inventory = inventory;
		this.errors = errors;
	}

	/** @param route provider identifier
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return provider's service page or lookup error
	 */
	@GetMapping
	public ResponseEntity<?> services(@PathVariable Map<String, String> route, @RequestParam Map<String, String> query,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return list(route, query, principal, request, inventory::services);
	}

	/** @param route provider and service identifiers
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return service and current Catalog revision or lookup error
	 */
	@GetMapping("/{serviceId}")
	public ResponseEntity<?> service(@PathVariable Map<String, String> route,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(route, principal);
		return target == null ? invalidIdentifier(request) : respond(inventory.service(target), request);
	}

	/** @param route provider and service identifiers
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return assigned Village page or lookup error
	 */
	@GetMapping("/{serviceId}/village-assignments")
	public ResponseEntity<?> villages(@PathVariable Map<String, String> route, @RequestParam Map<String, String> query,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return list(route, query, principal, request, inventory::villages);
	}

	/** @param route provider and service identifiers
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return registered asset page or lookup error
	 */
	@GetMapping("/{serviceId}/assets")
	public ResponseEntity<?> assets(@PathVariable Map<String, String> route, @RequestParam Map<String, String> query,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return list(route, query, principal, request, inventory::assets);
	}

	/** @param route provider, service and asset identifiers
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return one scoped asset or lookup error
	 */
	@GetMapping("/{serviceId}/assets/{assetId}")
	public ResponseEntity<?> asset(@PathVariable Map<String, String> route,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(route, principal);
		UUID asset = uuid(route.get("assetId"));
		return target == null || asset == null ? invalidIdentifier(request) : respond(inventory.asset(target, asset), request);
	}

	/** @param route provider and service identifiers
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return integration key metadata page or lookup error
	 */
	@GetMapping("/{serviceId}/api-keys")
	public ResponseEntity<?> keys(@PathVariable Map<String, String> route, @RequestParam Map<String, String> query,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return list(route, query, principal, request, inventory::keys);
	}

	/** @param route provider and service identifiers
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return recent ingestion receipt page or lookup error
	 */
	@GetMapping("/{serviceId}/kpi-receipts")
	public ResponseEntity<?> receipts(@PathVariable Map<String, String> route, @RequestParam Map<String, String> query,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return list(route, query, principal, request, inventory::receipts);
	}

	/** @param route provider and optional service identifiers
	 * @param query optional pagination
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @param fetch authorized inventory operation
	 * @return requested page or standardized error
	 */
	private ResponseEntity<?> list(Map<String, String> route, Map<String, String> query, GeographyReadPrincipal principal,
			HttpServletRequest request, BiFunction<Target, Pagination, Result<?>> fetch) {
		Target target = target(route, principal);
		if (target == null) {
			return invalidIdentifier(request);
		}
		int limit = integer(query.getOrDefault("limit", "20"));
		int offset = integer(query.getOrDefault("offset", "0"));
		if (limit < 1 || limit > 100 || offset < 0) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
					"Provide a limit from 1 to 100 and a nonnegative offset");
		}
		return respond(fetch.apply(target, new Pagination(limit, offset)), request);
	}

	/** @param route provider and optional service identifiers
	 * @param principal authenticated owner
	 * @return route scope or null when a supplied identifier is invalid
	 */
	private Target target(Map<String, String> route, GeographyReadPrincipal principal) {
		UUID provider = uuid(route.get("providerId"));
		UUID service = uuid(route.get("serviceId"));
		return provider == null || (route.containsKey("serviceId") && service == null) ? null
				: new Target(principal.accountId(), provider, service);
	}

	/** @param value submitted path value
	 * @return canonical UUID or null */
	private UUID uuid(String value) {
		if (value == null) {
			return null;
		}
		try {
			UUID id = UUID.fromString(value);
			return id.toString().equalsIgnoreCase(value) ? id : null;
		}
		catch (IllegalArgumentException invalid) {
			return null;
		}
	}

	/** @param value submitted query value
	 * @return parsed integer or -1 for invalid input */
	private int integer(String value) {
		try {
			return Integer.parseInt(value);
		}
		catch (NumberFormatException invalid) {
			return -1;
		}
	}

	/** @param result inventory operation outcome
	 * @param request current HTTP request
	 * @return body or concealed lookup error
	 */
	private ResponseEntity<?> respond(Result<?> result, HttpServletRequest request) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.body());
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ASSET_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "ASSET_NOT_FOUND", "Asset not found");
		};
	}

	/** @param request current HTTP request
	 * @return invalid identifier response */
	private ResponseEntity<?> invalidIdentifier(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_INVENTORY_IDENTIFIER", "Provide valid UUIDs for this route");
	}

	/** @param request current HTTP request
	 * @param status failure status
	 * @param code stable error code
	 * @param message safe description
	 * @return standard API error */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}
}
