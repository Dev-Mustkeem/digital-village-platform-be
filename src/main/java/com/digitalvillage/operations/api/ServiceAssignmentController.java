package com.digitalvillage.operations.api;

import java.util.List;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.DistrictServiceAssignment;
import com.digitalvillage.operations.ServiceAssignmentLifecycle;
import com.digitalvillage.operations.ServiceAssignmentLifecycle.Selection;
import com.digitalvillage.operations.StateServiceAssignment;
import com.digitalvillage.operations.TalukaServiceAssignment;
import com.digitalvillage.operations.VillageServiceAssignment;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Level;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Status;
import com.digitalvillage.shared.error.ApiErrorFactory;
import com.digitalvillage.shared.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes State, District, Taluka and Village Service Assignment operations. */
@RestController
public class ServiceAssignmentController {
	private final StateServiceAssignment states;
	private final DistrictServiceAssignment districts;
	private final TalukaServiceAssignment talukas;
	private final VillageServiceAssignment villages;
	private final ServiceAssignmentLifecycle lifecycle;
	private final ApiErrorFactory errors;

	/** @param states transactional State assignment coordinator
	 * @param districts transactional District assignment coordinator
	 * @param talukas transactional Taluka assignment coordinator
	 * @param villages transactional Village assignment coordinator
	 * @param lifecycle transactional assignment lifecycle coordinator
	 * @param errors shared API error factory
	 */
	public ServiceAssignmentController(StateServiceAssignment states, DistrictServiceAssignment districts,
			TalukaServiceAssignment talukas, VillageServiceAssignment villages, ServiceAssignmentLifecycle lifecycle,
			ApiErrorFactory errors) {
		this.states = states;
		this.districts = districts;
		this.talukas = talukas;
		this.villages = villages;
		this.lifecycle = lifecycle;
		this.errors = errors;
	}

	/** @param providerId Provider UUID from the request route
	 * @param serviceId service UUID from the request route
	 * @param input target State selection
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return created assignment or standardized failure
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/state-assignments",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> assign(@PathVariable String providerId, @PathVariable String serviceId,
			@RequestBody Input input, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID state = identifier(input.stateId());
		if (provider == null || service == null || state == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_STATE_ASSIGNMENT_INPUT",
					"Provide valid provider, service and State UUIDs");
		}
		var result = states.assign(principal.accountId(), provider, service, state, CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.assignment());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case STATE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "STATE_NOT_FOUND", "State not found");
			case SERVICE_NOT_APPROVED -> error(request, HttpStatus.CONFLICT, "SERVICE_NOT_APPROVED",
					"Approve the service revision before assignment");
			case STATE_INACTIVE -> error(request, HttpStatus.CONFLICT, "STATE_INACTIVE", "State is inactive");
			case ASSIGNMENT_CONFLICT -> error(request, HttpStatus.CONFLICT, "STATE_ASSIGNMENT_CONFLICT",
					"Service is already assigned to this State");
		};
	}

	/** @param providerId Provider UUID from the route
	 * @param serviceId service UUID from the route
	 * @param input target District selection
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return created District assignment or standardized failure
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/district-assignments",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> assignDistrict(@PathVariable String providerId, @PathVariable String serviceId,
			@RequestBody DistrictInput input, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID district = identifier(input.districtId());
		if (provider == null || service == null || district == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_DISTRICT_ASSIGNMENT_INPUT",
					"Provide valid provider, service and District UUIDs");
		}
		var result = districts.assign(principal.accountId(), provider, service, district, CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.assignment());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case DISTRICT_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "DISTRICT_NOT_FOUND", "District not found");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ACTIVE_PARENT_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_STATE_ASSIGNMENT_REQUIRED",
					"An active State assignment is required for this service");
			case ASSIGNMENT_CONFLICT -> error(request, HttpStatus.CONFLICT, "DISTRICT_ASSIGNMENT_CONFLICT",
					"Service is already assigned to this District");
		};
	}

	/** @param providerId Provider UUID from the request route
	 * @param serviceId service UUID from the request route
	 * @param input target Taluka selection
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return created Taluka assignment or standardized failure
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/taluka-assignments",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> assignTaluka(@PathVariable String providerId, @PathVariable String serviceId,
			@RequestBody TalukaInput input, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID taluka = identifier(input.talukaId());
		if (provider == null || service == null || taluka == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_TALUKA_ASSIGNMENT_INPUT",
					"Provide valid provider, service and Taluka UUIDs");
		}
		var result = talukas.assign(principal.accountId(), provider, service, taluka, CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.assignment());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case TALUKA_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "TALUKA_NOT_FOUND", "Taluka not found");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ACTIVE_PARENT_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED",
					"An active District assignment under an active State assignment is required for this service");
			case ASSIGNMENT_CONFLICT -> error(request, HttpStatus.CONFLICT, "TALUKA_ASSIGNMENT_CONFLICT",
					"Service is already assigned to this Taluka");
		};
	}

	/** @param providerId Provider UUID from the request route
	 * @param serviceId service UUID from the request route
	 * @param input target Village selection
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return created Village assignment or standardized failure
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/village-assignments",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> assignVillage(@PathVariable String providerId, @PathVariable String serviceId,
			@RequestBody VillageInput input, @AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID village = identifier(input.villageId());
		if (provider == null || service == null || village == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_VILLAGE_ASSIGNMENT_INPUT",
					"Provide valid provider, service and Village UUIDs");
		}
		var result = villages.assign(principal.accountId(), provider, service, village, CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result.assignment());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case VILLAGE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "VILLAGE_NOT_FOUND", "Village not found");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ACTIVE_PARENT_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_TALUKA_ASSIGNMENT_REQUIRED",
					"An active Taluka assignment with active District and State ancestors is required for this service");
			case ASSIGNMENT_CONFLICT -> error(request, HttpStatus.CONFLICT, "VILLAGE_ASSIGNMENT_CONFLICT",
					"Service is already assigned to this Village");
		};
	}

	/** @param providerId Provider UUID from the route
	 * @param serviceId service UUID from the route
	 * @param level assignment geography level
	 * @param assignmentId assignment UUID from the route
	 * @param status desired status from the query string
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return affected descendants without changing their status, or a standardized failure
	 */
	@GetMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/assignments/{level}/{assignmentId}/status")
	public ResponseEntity<?> previewStatus(@PathVariable String providerId, @PathVariable String serviceId,
			@PathVariable String level, @PathVariable String assignmentId, @RequestParam String status,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Selection selection = selection(principal, providerId, serviceId, level, assignmentId);
		Status next = status(status);
		if (selection == null || next == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_ASSIGNMENT_STATUS_INPUT",
					"Provide valid IDs, an assignment level, and ACTIVE or SUSPENDED");
		}
		var result = lifecycle.preview(selection, next);
		if (result.preview() != null) {
			return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(result.preview().eTag()).body(result.preview());
		}
		return lifecycleResponse(request, result);
	}

	/** @param providerId Provider UUID from the route
	 * @param serviceId service UUID from the route
	 * @param level assignment geography level
	 * @param assignmentId assignment UUID from the route
	 * @param input requested status and audit reason
	 * @param ifMatch strong entity tag from the preview
	 * @param principal authenticated executor
	 * @param request current HTTP request
	 * @return updated assignment receipt or standardized failure
	 */
	@PatchMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/assignments/{level}/{assignmentId}/status",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> changeStatus(@PathVariable String providerId, @PathVariable String serviceId,
			@PathVariable String level, @PathVariable String assignmentId, @RequestBody StatusInput input,
			@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Selection selection = selection(principal, providerId, serviceId, level, assignmentId);
		Status next = status(input.status());
		String reason = input.reason() == null ? "" : input.reason().strip();
		if (selection == null || next == null || reason.isEmpty() || reason.codePointCount(0, reason.length()) > 500
				|| reason.indexOf('\0') >= 0) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_ASSIGNMENT_STATUS_INPUT",
					"Provide valid IDs, an assignment level, ACTIVE or SUSPENDED, and a reason of 1 to 500 characters");
		}
		var result = lifecycle.change(selection, next, reason, CorrelationIdFilter.currentId(), ifMatch);
		return lifecycleResponse(request, result);
	}

	/** @param request current HTTP request
	 * @param result lifecycle outcome
	 * @return response with shared lifecycle status and error conventions
	 */
	private ResponseEntity<?> lifecycleResponse(HttpServletRequest request, ServiceAssignmentLifecycle.Result result) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.receipt());
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "ASSIGNMENT_NOT_FOUND", "Assignment not found");
			case STATUS_CONFLICT -> error(request, HttpStatus.CONFLICT, "ASSIGNMENT_STATUS_CONFLICT",
					"The assignment branch already has the requested status");
			case ACTIVE_PARENT_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_PARENT_ASSIGNMENT_REQUIRED",
					"All ancestor assignments must be active before reactivation");
			case CASCADE_CONFIRMATION_REQUIRED -> error(request, HttpStatus.PRECONDITION_REQUIRED,
					"ASSIGNMENT_CASCADE_CONFIRMATION_REQUIRED", "Preview the change and send its ETag in the If-Match header");
			case CASCADE_PREVIEW_CHANGED -> error(request, HttpStatus.PRECONDITION_FAILED, "ASSIGNMENT_CASCADE_PREVIEW_CHANGED",
					"Fetch a fresh preview and send its ETag in the If-Match header");
			case REACTIVATION_PREREQUISITES -> error(request, HttpStatus.CONFLICT, "ASSIGNMENT_REACTIVATION_UNAVAILABLE",
					"Reactivation requires an active provider, an approved pinned revision and active geography");
		};
	}

	/** @param principal authenticated executor
	 * @param providerId Provider UUID
	 * @param serviceId service UUID
	 * @param level submitted assignment level
	 * @param assignmentId assignment UUID
	 * @return validated assignment selection or null for malformed route parameters
	 */
	private Selection selection(GeographyReadPrincipal principal, String providerId, String serviceId, String level,
			String assignmentId) {
		UUID provider = identifier(providerId);
		UUID service = identifier(serviceId);
		UUID id = identifier(assignmentId);
		Level target = Level.fromRoute(level);
		return provider == null || service == null || id == null || target == null ? null
				: new Selection(principal.accountId(), provider, service, target, id);
	}

	/** @param text submitted assignment status
	 * @return supported status or null for invalid input
	 */
	private Status status(String text) {
		return switch (text) {
			case "ACTIVE" -> Status.ACTIVE;
			case "SUSPENDED" -> Status.SUSPENDED;
			case null, default -> null;
		};
	}

	/** @param text submitted identifier
	 * @return canonical UUID or null when malformed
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

	/** @param request current HTTP request
	 * @param status response status
	 * @param code stable error code
	 * @param message safe response description
	 * @return standard error response
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param stateId UUID of the active target State */
	public record Input(String stateId) {}

	/** @param districtId UUID of the target District */
	public record DistrictInput(String districtId) {}

	/** @param talukaId UUID of the target Taluka */
	public record TalukaInput(String talukaId) {}

	/** @param villageId UUID of the target Village */
	public record VillageInput(String villageId) {}

	/** @param status requested resulting status
	 * @param reason justification recorded in the audit history
	 */
	public record StatusInput(String status, String reason) {}
}
