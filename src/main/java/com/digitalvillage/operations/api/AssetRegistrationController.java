package com.digitalvillage.operations.api;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.asset.application.AssetRegistry.Placement;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.VillageAssetRegistration;
import com.digitalvillage.shared.error.ApiErrorFactory;
import com.digitalvillage.shared.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Accepts provider-owner requests to register assets in assigned Villages. */
@RestController
public class AssetRegistrationController {
	private static final Pattern EXTERNAL_CODE_FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
	private static final Pattern CATEGORY_FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
	private final VillageAssetRegistration registration;
	private final ApiErrorFactory errors;

	/** @param registration Village asset registration coordinator
	 * @param errors standardized API response factory
	 */
	public AssetRegistrationController(VillageAssetRegistration registration, ApiErrorFactory errors) {
		this.registration = registration;
		this.errors = errors;
	}

	/** @param providerId owning provider UUID
	 * @param serviceId assigned service UUID
	 * @param input asset identity and Village placement
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return created asset or standardized scope, eligibility or conflict response
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/assets", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> register(@PathVariable String providerId, @PathVariable String serviceId,
			@RequestBody AssetInput input, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID village = identifier(input.villageId());
		String code = trimmed(input.externalAssetCode());
		String name = trimmed(input.name());
		String category = trimmed(input.category());
		if (provider == null || service == null || village == null || !EXTERNAL_CODE_FORMAT.matcher(code).matches()
				|| name.isEmpty() || name.codePointCount(0, name.length()) > 160
				|| name.codePoints().anyMatch(Character::isISOControl) || !CATEGORY_FORMAT.matcher(category).matches()) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_ASSET_INPUT",
					"Provide valid provider, service and Village UUIDs, an external asset code, name and category");
		}
		var result = registration.register(principal.accountId(), provider, service, new Placement(village, code, name, category),
				CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.asset());
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ACTIVE_COVERAGE_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED",
					"The service requires active Village coverage before asset registration");
			case CODE_CONFLICT -> error(request, HttpStatus.CONFLICT, "ASSET_CODE_CONFLICT",
					"The external asset code already exists for this provider and service");
		};
	}

	/** @param text submitted UUID string
	 * @return canonical UUID or null for malformed input
	 */
	private UUID identifier(String text) {
		if (text == null) {
			return null;
		}
		try {
			UUID id = UUID.fromString(text);
			return id.toString().equalsIgnoreCase(text) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param text submitted text
	 * @return trimmed text or an empty string for missing input
	 */
	private String trimmed(String text) {
		return text == null ? "" : text.strip();
	}

	/** @param request current HTTP request
	 * @param status HTTP error status
	 * @param code stable machine-readable error code
	 * @param message safe error message
	 * @return standardized error response
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param villageId primary Village UUID
	 * @param externalAssetCode provider-defined external code
	 * @param name operational display name
	 * @param category provider-defined category code
	 */
	public record AssetInput(String villageId, String externalAssetCode, String name, String category) {}
}
