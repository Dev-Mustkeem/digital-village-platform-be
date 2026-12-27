package com.digitalvillage.operations.api;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.kpi.application.KpiSchema;
import com.digitalvillage.operations.KpiDefinitionWorkflow;
import com.digitalvillage.operations.KpiDefinitionWorkflow.Result;
import com.digitalvillage.operations.KpiDefinitionWorkflow.Target;
import com.digitalvillage.shared.error.ApiErrorFactory;
import com.digitalvillage.shared.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes the service-scoped KPI definition and version approval APIs. */
@RestController
@RequestMapping("/api/v1/providers/{providerId}/services/{serviceId}/kpi-definitions")
public class KpiDefinitionController {
	private static final Instant LATEST_EFFECTIVE_FROM = Instant.parse("9999-12-31T23:59:59.999999Z");
	private final KpiDefinitionWorkflow workflow;
	private final ApiErrorFactory errors;

	/** @param workflow transactional KPI coordinator
	 * @param errors standardized error factory
	 */
	public KpiDefinitionController(KpiDefinitionWorkflow workflow, ApiErrorFactory errors) {
		this.workflow = workflow;
		this.errors = errors;
	}

	/** @param route provider and service route identifiers
	 * @param input stable code and initial schema
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return first draft version or a standardized error
	 */
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> create(@PathVariable Map<String, String> route, @RequestBody DefinitionInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(route, principal);
		return target == null ? invalidRoute(request) : respond(workflow.create(target, input.code(), input.schema(),
				CorrelationIdFilter.currentId()), HttpStatus.CREATED, request);
	}

	/** @param route provider, service and KPI definition identifiers
	 * @param input new immutable schema content
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return next draft version or a standardized error
	 */
	@PostMapping(path = "/{definitionId}/versions", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> append(@PathVariable Map<String, String> route, @RequestBody KpiSchema input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Target target = target(route, principal);
		UUID definition = identifier(route.get("definitionId"));
		return target == null || definition == null ? invalidRoute(request)
				: respond(workflow.append(target, definition, input, CorrelationIdFilter.currentId()), HttpStatus.CREATED, request);
	}

	/** @param route provider, service, definition and version identifiers
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return submitted version or a standardized error
	 */
	@PostMapping("/{definitionId}/versions/{version}/submit")
	public ResponseEntity<?> submit(@PathVariable Map<String, String> route,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return transition(route, principal, false, null, request);
	}

	/** @param route provider, service, definition and version identifiers
	 * @param input optional scheduled start inside the approval JSON body
	 * @param principal authenticated approver
	 * @param request current HTTP request
	 * @return approved version or a standardized error
	 */
	@PostMapping(path = "/{definitionId}/versions/{version}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> approve(@PathVariable Map<String, String> route, @RequestBody ApprovalInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Instant effective = null;
		if (input.effectiveFrom() != null) {
			try {
				effective = Instant.parse(input.effectiveFrom());
				if (effective.isAfter(LATEST_EFFECTIVE_FROM)) {
					return invalidEffectiveDate(request);
				}
			}
			catch (DateTimeParseException invalid) {
				return invalidEffectiveDate(request);
			}
		}
		return transition(route, principal, true, effective, request);
	}

	/** @param route provider and service route identifiers
	 * @param limit requested page size
	 * @param offset requested offset
	 * @param principal authenticated owner or reviewer
	 * @param request current HTTP request
	 * @return scoped page of definitions or a standardized error
	 */
	@GetMapping
	public ResponseEntity<?> list(@PathVariable Map<String, String> route, @RequestParam(defaultValue = "20") String limit,
			@RequestParam(defaultValue = "0") String offset, @AuthenticationPrincipal GeographyReadPrincipal principal,
			HttpServletRequest request) {
		Target target = target(route, principal);
		int size = number(limit);
		int start = number(offset);
		if (target == null) {
			return invalidRoute(request);
		}
		return size < 1 || size > 100 || start < 0 ? invalidPage(request)
				: respond(workflow.list(target, size, start), HttpStatus.OK, request);
	}

	/** @param route provider, service and definition identifiers
	 * @param limit requested page size
	 * @param offset requested offset
	 * @param principal authenticated owner or reviewer
	 * @param request current HTTP request
	 * @return scoped page of version history or a standardized error
	 */
	@GetMapping("/{definitionId}/versions")
	public ResponseEntity<?> versions(@PathVariable Map<String, String> route, @RequestParam(defaultValue = "20") String limit,
			@RequestParam(defaultValue = "0") String offset, @AuthenticationPrincipal GeographyReadPrincipal principal,
			HttpServletRequest request) {
		Target target = target(route, principal);
		UUID definition = identifier(route.get("definitionId"));
		int size = number(limit);
		int start = number(offset);
		if (target == null || definition == null) {
			return invalidRoute(request);
		}
		return size < 1 || size > 100 || start < 0 ? invalidPage(request)
				: respond(workflow.versions(target, definition, size, start), HttpStatus.OK, request);
	}

	/** @param route provider, service, definition and version identifiers
	 * @param principal authenticated executor
	 * @param approval whether this action approves the version
	 * @param effective optional scheduled time
	 * @param request current HTTP request
	 * @return updated version or a standardized error
	 */
	private ResponseEntity<?> transition(Map<String, String> route, GeographyReadPrincipal principal, boolean approval,
			Instant effective, HttpServletRequest request) {
		Target target = target(route, principal);
		UUID definition = identifier(route.get("definitionId"));
		int version = number(route.get("version"));
		return target == null || definition == null || version < 1 ? invalidRoute(request)
				: respond(workflow.transition(target, definition, version, approval, effective, CorrelationIdFilter.currentId()),
						HttpStatus.OK, request);
	}

	/** @param route provider and service path identifiers
	 * @param principal authenticated executor
	 * @return validated service target or null
	 */
	private Target target(Map<String, String> route, GeographyReadPrincipal principal) {
		UUID provider = identifier(route.get("providerId"));
		UUID service = identifier(route.get("serviceId"));
		return provider == null || service == null ? null : new Target(principal.accountId(), provider, service);
	}

	/** @param text submitted UUID
	 * @return canonical UUID or null */
	private UUID identifier(String text) {
		try {
			UUID id = UUID.fromString(text);
			return id.toString().equalsIgnoreCase(text) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param text submitted integer
	 * @return parsed integer or -1 if invalid */
	private int number(String text) {
		try {
			return Integer.parseInt(text);
		}
		catch (NumberFormatException malformed) {
			return -1;
		}
	}

	/** @param result workflow result
	 * @param success response status on success
	 * @param request current HTTP request
	 * @return standardized API response */
	private ResponseEntity<?> respond(Result<?> result, HttpStatus success, HttpServletRequest request) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(success).cacheControl(CacheControl.noStore()).body(result.payload());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case DEFINITION_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "KPI_DEFINITION_NOT_FOUND", "KPI definition not found");
			case VERSION_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "KPI_VERSION_NOT_FOUND", "KPI version not found");
			case INVALID_SCHEMA -> error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_SCHEMA",
					"Provide a valid code, value type, unit, validation and aggregation settings");
			case CODE_CONFLICT -> error(request, HttpStatus.CONFLICT, "KPI_CODE_CONFLICT", "KPI code already exists for this service");
			case STATE_CONFLICT -> error(request, HttpStatus.CONFLICT, "KPI_VERSION_STATE_CONFLICT",
					"KPI version is not in the required workflow state");
			case EFFECTIVE_CONFLICT -> error(request, HttpStatus.CONFLICT, "KPI_EFFECTIVE_FROM_CONFLICT",
					"Approval must follow prior approved version numbers and effective times");
			case SERVICE_APPROVAL_REQUIRED -> error(request, HttpStatus.CONFLICT, "KPI_SERVICE_APPROVAL_REQUIRED",
					"Approve the service before approving its KPI definition versions");
			case RATIO_INPUTS_REQUIRED -> error(request, HttpStatus.CONFLICT, "KPI_RATIO_INPUTS_REQUIRED",
					"Both ratio inputs need effective numeric non-ratio KPI versions in this service");
		};
	}

	/** @param request current HTTP request
	 * @return malformed route response */
	private ResponseEntity<?> invalidRoute(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_IDENTIFIER", "Provide valid UUIDs and a positive version number");
	}

	/** @param request current HTTP request
	 * @return invalid pagination response */
	private ResponseEntity<?> invalidPage(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Provide a limit from 1 to 100 and a nonnegative offset");
	}

	/** @param request current HTTP request
	 * @return invalid effective-time response */
	private ResponseEntity<?> invalidEffectiveDate(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_EFFECTIVE_FROM", "Provide an ISO-8601 instant through year 9999");
	}

	/** @param request current HTTP request
	 * @param status error status
	 * @param code stable error code
	 * @param message safe description
	 * @return standardized error response */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param code stable service-local code
	 * @param schema initial draft schema */
	public record DefinitionInput(String code, KpiSchema schema) {}

	/** @param effectiveFrom optional ISO-8601 effective time */
	public record ApprovalInput(String effectiveFrom) {}
}
