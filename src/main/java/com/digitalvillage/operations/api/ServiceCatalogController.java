package com.digitalvillage.operations.api;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.ServiceCatalogWorkflow;
import com.digitalvillage.operations.ServiceCatalogWorkflow.Result;
import com.digitalvillage.servicecatalog.application.CatalogDirectory.Transition;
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

/** Exposes authorized Service Catalog draft, submission, and approval workflows. */
@RestController
@RequestMapping("/api/v1/providers/{providerId}/services")
public class ServiceCatalogController {
	private static final Pattern CODE_FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,31}");
	private final ServiceCatalogWorkflow workflow;
	private final ApiErrorFactory errors;

	/** @param workflow Catalog workflow coordinator
	 * @param errors shared error factory
	 */
	public ServiceCatalogController(ServiceCatalogWorkflow workflow, ApiErrorFactory errors) {
		this.workflow = workflow;
		this.errors = errors;
	}

	/** @param providerId provider UUID path value
	 * @param input draft details
	 * @param principal authenticated owner
	 * @param request current HTTP request
	 * @return created draft or a safe validation, scope or conflict response
	 */
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> draft(@PathVariable String providerId, @RequestBody DraftInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		if (provider == null) {
			return invalidIdentifier(request);
		}
		String code = input.code() == null ? "" : input.code().strip();
		String name = input.name() == null ? "" : input.name().strip();
		String description = input.description() == null ? "" : input.description().strip();
		if (!CODE_FORMAT.matcher(code).matches() || name.isEmpty() || invalidText(name, 160)
				|| invalidText(description, 2000)) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_SERVICE_INPUT", "Provide a valid service code, name and description");
		}
		return respond(workflow.create(principal.accountId(), provider, code.toUpperCase(Locale.ROOT), name,
				description.isEmpty() ? null : description, CorrelationIdFilter.currentId()), HttpStatus.CREATED, request);
	}

	/** @param providerId provider UUID path value
	 * @param serviceId service UUID path value
	 * @param principal authenticated owner
	 * @param request current HTTP request
	 * @return submitted draft or a safe error
	 */
	@PostMapping("/{serviceId}/submit")
	public ResponseEntity<?> submit(@PathVariable String providerId, @PathVariable String serviceId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return transition(providerId, serviceId, principal, Transition.SUBMIT, request);
	}

	/** @param providerId provider UUID path value
	 * @param serviceId service UUID path value
	 * @param principal authenticated approver
	 * @param request current HTTP request
	 * @return approved revision or a safe error
	 */
	@PostMapping("/{serviceId}/approve")
	public ResponseEntity<?> approve(@PathVariable String providerId, @PathVariable String serviceId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return transition(providerId, serviceId, principal, Transition.APPROVE, request);
	}

	/** @param providerId provider UUID path value
	 * @param serviceId service UUID path value
	 * @param principal authenticated executor
	 * @param transition approved workflow action
	 * @param request current HTTP request
	 * @return updated revision or a safe error
	 */
	private ResponseEntity<?> transition(String providerId, String serviceId, GeographyReadPrincipal principal,
			Transition transition, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		if (provider == null || service == null) {
			return invalidIdentifier(request);
		}
		return respond(workflow.transition(principal.accountId(), provider, service, transition,
				CorrelationIdFilter.currentId()), HttpStatus.OK, request);
	}

	/** @param value submitted text
	 * @param maximum maximum number of Unicode code points
	 * @return whether the value is too long or contains control characters
	 */
	private boolean invalidText(String value, int maximum) {
		return value.codePointCount(0, value.length()) > maximum || value.codePoints().anyMatch(Character::isISOControl);
	}

	/** @param text submitted path value
	 * @return canonical UUID or null for invalid input
	 */
	private UUID identifier(String text) {
		try {
			UUID id = UUID.fromString(text);
			return id.toString().equalsIgnoreCase(text) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param request current HTTP request
	 * @return invalid identifier response
	 */
	private ResponseEntity<?> invalidIdentifier(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_PATH_PARAMETER", "Provider and service identifiers must be UUIDs");
	}

	/** @param result result of the workflow action
	 * @param successStatus HTTP status when successful
	 * @param request current HTTP request
	 * @return revision payload or standardized business error
	 */
	private ResponseEntity<?> respond(Result result, HttpStatus successStatus, HttpServletRequest request) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(successStatus).cacheControl(CacheControl.noStore()).body(result.revision());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case CODE_CONFLICT -> error(request, HttpStatus.CONFLICT, "SERVICE_CODE_CONFLICT", "Service code already exists");
			case STATE_CONFLICT -> error(request, HttpStatus.CONFLICT, "SERVICE_STATE_CONFLICT",
					"Service revision is not in the required state");
		};
	}

	/** @param request current HTTP request
	 * @param status response status
	 * @param code stable error code
	 * @param message safe response message
	 * @return standard API error
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param code provider-local service code
	 * @param name required revision display name
	 * @param description optional revision description
	 */
	public record DraftInput(String code, String name, String description) {}
}
