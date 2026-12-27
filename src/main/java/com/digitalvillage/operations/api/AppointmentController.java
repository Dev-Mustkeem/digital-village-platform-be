package com.digitalvillage.operations.api;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.AppointmentWorkflow;
import com.digitalvillage.operations.AppointmentWorkflow.Result;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes provider slot availability and exclusive citizen appointment booking. */
@RestController
public class AppointmentController {
	private final AppointmentWorkflow appointments;
	private final ApiErrorFactory errors;

	/** @param appointments appointment workflows
	 * @param errors standard error factory
	 */
	public AppointmentController(AppointmentWorkflow appointments, ApiErrorFactory errors) {
		this.appointments = appointments;
		this.errors = errors;
	}

	/** @param providerId owning provider UUID
	 * @param serviceId owning service UUID
	 * @param assignmentId Village assignment UUID
	 * @param input slot time interval
	 * @param principal authenticated provider owner
	 * @param request current HTTP request
	 * @return created slot or safe failure
	 */
	@PostMapping(path = "/api/v1/providers/{providerId}/services/{serviceId}/village-assignments/{assignmentId}/appointment-slots",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> createSlot(@PathVariable String providerId, @PathVariable String serviceId,
			@PathVariable String assignmentId, @RequestBody SlotInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = uuid(providerId);
		UUID service = uuid(serviceId);
		UUID assignment = uuid(assignmentId);
		Instant startsAt = instant(input.startsAt());
		Instant endsAt = instant(input.endsAt());
		if (provider == null || service == null || assignment == null || startsAt == null || endsAt == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_APPOINTMENT_SLOT",
					"Provide valid provider, service and assignment UUIDs and UTC slot timestamps");
		}
		return respond(appointments.createSlot(principal.accountId(), provider, service, assignment, startsAt, endsAt,
				CorrelationIdFilter.currentId()), HttpStatus.CREATED, request);
	}

	/** @param villageId selected Village UUID
	 * @param assignmentId public Village assignment UUID
	 * @param query pagination query
	 * @param principal authenticated citizen
	 * @param request current HTTP request
	 * @return available future slot page
	 */
	@GetMapping("/api/v1/citizens/me/villages/{villageId}/services/{assignmentId}/appointment-slots")
	public ResponseEntity<?> available(@PathVariable String villageId, @PathVariable String assignmentId,
			@RequestParam Map<String, String> query, @AuthenticationPrincipal GeographyReadPrincipal principal,
			HttpServletRequest request) {
		UUID village = uuid(villageId);
		UUID assignment = uuid(assignmentId);
		int limit = integer(query.getOrDefault("limit", "20"));
		int offset = integer(query.getOrDefault("offset", "0"));
		if (village == null || assignment == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_APPOINTMENT_IDENTIFIER", "Provide valid UUIDs for this request");
		}
		if (limit < 1 || limit > 100 || offset < 0) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
					"Provide a limit from 1 to 100 and a nonnegative offset");
		}
		return respond(appointments.available(principal.accountId(), village, assignment, limit, offset), HttpStatus.OK, request);
	}

	/** @param villageId selected Village UUID
	 * @param assignmentId public Village assignment UUID
	 * @param input requested slot identifier
	 * @param principal authenticated citizen
	 * @param request current HTTP request
	 * @return created appointment or safe conflict
	 */
	@PostMapping(path = "/api/v1/citizens/me/villages/{villageId}/services/{assignmentId}/appointments",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> book(@PathVariable String villageId, @PathVariable String assignmentId,
			@RequestBody BookingInput input, @AuthenticationPrincipal GeographyReadPrincipal principal,
			HttpServletRequest request) {
		UUID village = uuid(villageId);
		UUID assignment = uuid(assignmentId);
		UUID slot = uuid(input.slotId());
		if (village == null || assignment == null || slot == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_APPOINTMENT_IDENTIFIER", "Provide valid UUIDs for this request");
		}
		return respond(appointments.book(principal.accountId(), village, assignment, slot, CorrelationIdFilter.currentId()),
				HttpStatus.CREATED, request);
	}

	/** @param result workflow result
	 * @param success success status
	 * @param request current HTTP request
	 * @return standardized API response
	 */
	private ResponseEntity<?> respond(Result<?> result, HttpStatus success, HttpServletRequest request) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(success).cacheControl(CacheControl.noStore()).body(result.body());
			case INVALID_SLOT_TIME -> error(request, HttpStatus.BAD_REQUEST, "INVALID_APPOINTMENT_SLOT",
					"The slot must start in the future, end after it starts, and last no more than 24 hours");
			case PROVIDER_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service not found");
			case ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED -> error(request, HttpStatus.CONFLICT,
					"ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED", "Active Village service coverage is required");
			case SLOT_TIME_CONFLICT -> error(request, HttpStatus.CONFLICT, "APPOINTMENT_SLOT_CONFLICT",
					"The slot is not future availability or already exists");
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case VILLAGE_SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "VILLAGE_SERVICE_NOT_FOUND",
					"Village service not found");
			case NOT_ELIGIBLE -> error(request, HttpStatus.CONFLICT, "APPOINTMENT_BOOKING_NOT_ELIGIBLE",
					"The citizen or service is not currently eligible for booking");
			case SLOT_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "APPOINTMENT_SLOT_NOT_FOUND",
					"Appointment slot not found");
			case SLOT_ALREADY_BOOKED -> error(request, HttpStatus.CONFLICT, "APPOINTMENT_SLOT_ALREADY_BOOKED",
					"Appointment slot is no longer available");
		};
	}

	/** @param value submitted UUID
	 * @return canonical UUID or null
	 */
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

	/** @param value submitted timestamp
	 * @return parsed UTC instant or null
	 */
	private Instant instant(String value) {
		try {
			return value == null ? null : Instant.parse(value);
		}
		catch (DateTimeParseException invalid) {
			return null;
		}
	}

	/** @param value submitted integer
	 * @return parsed integer or -1
	 */
	private int integer(String value) {
		try {
			return Integer.parseInt(value);
		}
		catch (NumberFormatException invalid) {
			return -1;
		}
	}

	/** @param request current HTTP request
	 * @param status error status
	 * @param code stable error code
	 * @param message safe error description
	 * @return standard error envelope
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param startsAt inclusive UTC start timestamp
	 * @param endsAt exclusive UTC end timestamp
	 */
	public record SlotInput(String startsAt, String endsAt) {}

	/** @param slotId requested available slot UUID */
	public record BookingInput(String slotId) {}
}
