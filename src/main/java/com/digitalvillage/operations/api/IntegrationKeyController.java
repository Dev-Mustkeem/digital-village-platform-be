package com.digitalvillage.operations.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.IntegrationKeyManagement;
import com.digitalvillage.operations.IntegrationKeyManagement.Outcome;
import com.digitalvillage.operations.IntegrationKeyManagement.Target;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes JWT-protected provider-owner integration credential management. */
@RestController
@RequestMapping("/api/v1/providers/{providerId}/services/{serviceId}/api-keys")
public class IntegrationKeyController {
	private final IntegrationKeyManagement management;
	private final ApiErrorFactory errors;

	/** @param management integration key management workflows
	 * @param errors standard error factory
	 */
	public IntegrationKeyController(IntegrationKeyManagement management, ApiErrorFactory errors) {
		this.management = management;
		this.errors = errors;
	}

	/** @param identifiers provider and service UUIDs
	 * @param input key name and optional validity
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return one-time key issuance or a safe error
	 */
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> create(@PathVariable Map<String, String> identifiers, @RequestBody KeyInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(identifiers, principal);
		String name = clean(input.name(), 80);
		int days = input.expiresInDays() == null ? 90 : input.expiresInDays();
		if (target == null || name == null || days < 1 || days > 90) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_API_KEY_INPUT",
					"Provide valid provider and service UUIDs, a name, and a validity from 1 to 90 days");
		}
		var result = management.create(target, name, days, CorrelationIdFilter.currentId());
		return result.outcome() == Outcome.OK
				? ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.issued())
				: missing(request, result.outcome());
	}

	/** @param identifiers provider, service and key UUIDs
	 * @param input revocation justification
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return no content if revoked or already revoked, otherwise a safe error
	 */
	@PostMapping(path = "/{keyId}/revoke", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> revoke(@PathVariable Map<String, String> identifiers, @RequestBody RevokeInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(identifiers, principal);
		UUID key = uuid(identifiers.get("keyId"));
		String reason = clean(input.reason(), 500);
		if (target == null || key == null || reason == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_API_KEY_INPUT",
					"Provide valid provider, service and key UUIDs, and a revocation reason");
		}
		Outcome outcome = management.revoke(target, key, reason, CorrelationIdFilter.currentId());
		return outcome == Outcome.OK ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
				: missing(request, outcome);
	}

	/** @param identifiers provider and service route identifiers
	 * @param principal authenticated executor
	 * @return parsed service target, or null for malformed identifiers
	 */
	private Target target(Map<String, String> identifiers, GeographyReadPrincipal principal) {
		UUID provider = uuid(identifiers.get("providerId"));
		UUID service = uuid(identifiers.get("serviceId"));
		return provider == null || service == null ? null : new Target(principal.accountId(), provider, service);
	}

	/** @param value UUID route value
	 * @return canonical UUID or null
	 */
	private UUID uuid(String value) {
		try {
			UUID id = UUID.fromString(value);
			return id.toString().equalsIgnoreCase(value) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param text submitted operational text
	 * @param maximum maximum length in Unicode code points
	 * @return usable trimmed text, or null
	 */
	private String clean(String text, int maximum) {
		if (text == null) {
			return null;
		}
		String value = text.strip();
		return value.isEmpty() || value.codePointCount(0, value.length()) > maximum
				|| value.codePoints().anyMatch(Character::isISOControl) ? null : value;
	}

	/** @param request current HTTP request
	 * @param outcome resource lookup failure
	 * @return concealed resource error
	 */
	private ResponseEntity<?> missing(HttpServletRequest request, Outcome outcome) {
		return error(request, HttpStatus.NOT_FOUND, outcome.name(), "Requested provider, service or key not found");
	}

	/** @param request current HTTP request
	 * @param status error status
	 * @param code stable error code
	 * @param message safe message
	 * @return standardized error
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param name credential label
	 * @param expiresInDays optional validity, default 90
	 */
	public record KeyInput(String name, Integer expiresInDays) {}

	/** @param reason revocation justification */
	public record RevokeInput(String reason) {}
}
