package com.digitalvillage.operations.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.digitalvillage.citizen.application.CitizenDirectory.Settings;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.CitizenAccess;
import com.digitalvillage.operations.CitizenAccess.Result;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Serves citizen access, public discovery and controlled Village service publication. */
@RestController
@RequestMapping("/api/v1")
public class CitizenAccessController {
	private final CitizenAccess citizens;
	private final ApiErrorFactory errors;

	/** @param citizens public and citizen workflows
	 * @param errors standard error factory
	 */
	public CitizenAccessController(CitizenAccess citizens, ApiErrorFactory errors) {
		this.citizens = citizens;
		this.errors = errors;
	}

	/** @param input citizen signup credentials and initial Village preference
	 * @param request current HTTP request
	 * @return created profile or a safe failure
	 */
	@PostMapping(path = "/citizens/register", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> register(@RequestBody Registration input, HttpServletRequest request) {
		UUID village = uuid(input.villageId());
		return village == null ? invalidIdentifier(request)
				: respond(citizens.register(input.fullName(), input.email(), input.phoneNumber(), input.password(),
						village, request.getRemoteAddr()),
						HttpStatus.CREATED, request);
	}

	/** @param input proof of control of a legacy account and its new contact details
	 * @param request current HTTP request
	 * @return upgraded profile or a safe credential failure
	 */
	@PostMapping(path = "/citizens/complete-registration", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> completeRegistration(@RequestBody LegacyRegistration input, HttpServletRequest request) {
		return respond(citizens.completeRegistration(input.username(), input.password(), input.fullName(), input.email(),
				input.phoneNumber(), request.getRemoteAddr()), HttpStatus.OK, request);
	}

	/** @param input citizen credentials
	 * @param request current HTTP request
	 * @return session tokens or a safe credential failure
	 */
	@PostMapping(path = "/citizens/login", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> login(@RequestBody Login input, HttpServletRequest request) {
		return respond(citizens.login(input.email(), input.phoneNumber(), input.password(), request.getRemoteAddr()),
				HttpStatus.OK, request);
	}

	/** @param principal authenticated citizen
	 * @param request current HTTP request
	 * @return only the caller's profile
	 */
	@GetMapping("/citizens/me")
	public ResponseEntity<?> profile(@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return respond(citizens.profile(principal.accountId()), HttpStatus.OK, request);
	}

	/** @param input selected Village preference
	 * @param principal authenticated citizen
	 * @param request current HTTP request
	 * @return updated citizen profile or a safe failure
	 */
	@PutMapping(path = "/citizens/me/village", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> selectVillage(@RequestBody VillageInput input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID village = uuid(input.villageId());
		return village == null ? invalidIdentifier(request)
				: respond(citizens.selectVillage(principal.accountId(), village), HttpStatus.OK, request);
	}

	/** @param query optional public search and pagination
	 * @param request current HTTP request
	 * @return page of active public Villages
	 */
	@GetMapping("/public/villages")
	public ResponseEntity<?> villages(@RequestParam Map<String, String> query, HttpServletRequest request) {
		String search = query.getOrDefault("q", "").strip();
		int limit = integer(query.getOrDefault("limit", "20"));
		int offset = integer(query.getOrDefault("offset", "0"));
		if (search.codePointCount(0, search.length()) > 64 || search.codePoints().anyMatch(Character::isISOControl)) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_VILLAGE_SEARCH", "Provide a search term of up to 64 characters");
		}
		return validPage(limit, offset) ? respond(citizens.villages(search, limit, offset), HttpStatus.OK, request)
				: invalidPage(request);
	}

	/** @param villageId public Village UUID
	 * @param query optional pagination
	 * @param request current HTTP request
	 * @return visible service page for an active Village
	 */
	@GetMapping("/public/villages/{villageId}/services")
	public ResponseEntity<?> services(@PathVariable String villageId, @RequestParam Map<String, String> query,
			HttpServletRequest request) {
		UUID village = uuid(villageId);
		int limit = integer(query.getOrDefault("limit", "20"));
		int offset = integer(query.getOrDefault("offset", "0"));
		if (village == null) {
			return invalidIdentifier(request);
		}
		return validPage(limit, offset) ? respond(citizens.services(village, limit, offset), HttpStatus.OK, request)
				: invalidPage(request);
	}

	/** @param villageId selected Village UUID
	 * @param assignmentId publicly visible Village service assignment UUID
	 * @param principal authenticated citizen
	 * @param request current HTTP request
	 * @return precheck result or safe lookup failure
	 */
	@GetMapping("/citizens/me/villages/{villageId}/services/{assignmentId}/booking-eligibility")
	public ResponseEntity<?> eligibility(@PathVariable String villageId, @PathVariable String assignmentId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID village = uuid(villageId);
		UUID assignment = uuid(assignmentId);
		return village == null || assignment == null ? invalidIdentifier(request)
				: respond(citizens.eligibility(principal.accountId(), village, assignment), HttpStatus.OK, request);
	}

	/** @param providerId owning provider UUID
	 * @param serviceId owning service UUID
	 * @param assignmentId Village assignment UUID
	 * @param input full replacement publication policy
	 * @param principal authenticated global publisher
	 * @param request current HTTP request
	 * @return saved publication settings or safe failure
	 */
	@PutMapping(path = "/providers/{providerId}/services/{serviceId}/village-assignments/{assignmentId}/citizen-settings",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> publish(@PathVariable String providerId, @PathVariable String serviceId,
			@PathVariable String assignmentId, @RequestBody Publication input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = uuid(providerId);
		UUID service = uuid(serviceId);
		UUID assignment = uuid(assignmentId);
		if (provider == null || service == null || assignment == null) {
			return invalidIdentifier(request);
		}
		String name = clean(input.publicName(), 160);
		String summary = clean(input.publicSummary(), 500);
		if (name == null || (input.publicSummary() != null && summary == null) || input.published() == null
				|| input.bookingEnabled() == null || (!input.published() && input.bookingEnabled())) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_CITIZEN_PUBLICATION",
					"Provide a public name and both flags. Enable booking only for a published service");
		}
		var settings = new Settings(assignment, name, summary, input.published(), input.bookingEnabled());
		return respond(citizens.publish(principal.accountId(), provider, service, settings, CorrelationIdFilter.currentId()),
				HttpStatus.OK, request);
	}

	/** @param result domain result
	 * @param success success status
	 * @param request current HTTP request
	 * @return standardized API response
	 */
	private ResponseEntity<?> respond(Result<?> result, HttpStatus success, HttpServletRequest request) {
		return switch (result.outcome()) {
			case OK -> ResponseEntity.status(success).cacheControl(CacheControl.noStore()).body(result.body());
			case INVALID_REGISTRATION -> error(request, HttpStatus.BAD_REQUEST, "INVALID_CITIZEN_REGISTRATION",
					"Provide a full name, valid email and phone number, and a password of 6 to 128 characters for signup");
			case CONTACT_UNAVAILABLE -> error(request, HttpStatus.CONFLICT, "CITIZEN_CONTACT_UNAVAILABLE",
					"These contact details are unavailable");
			case RATE_LIMITED -> error(request, HttpStatus.TOO_MANY_REQUESTS, "CITIZEN_RATE_LIMITED", "Try again later");
			case VILLAGE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "VILLAGE_NOT_FOUND", "Village not found");
			case INVALID_CREDENTIALS -> error(request, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials");
			case TOKEN_UNAVAILABLE -> error(request, HttpStatus.SERVICE_UNAVAILABLE, "TOKEN_ISSUANCE_UNAVAILABLE",
					"Token issuance is unavailable");
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case VILLAGE_SERVICE_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "VILLAGE_SERVICE_NOT_FOUND",
					"Village service not found");
		};
	}

	/** @param submitted supplied value
	 * @param maximum maximum Unicode code-point length
	 * @return trimmed usable text or null
	 */
	private String clean(String submitted, int maximum) {
		if (submitted == null) {
			return null;
		}
		String value = submitted.strip();
		return value.isEmpty() || value.codePointCount(0, value.length()) > maximum
				|| value.codePoints().anyMatch(Character::isISOControl) ? null : value;
	}

	/** @param value submitted UUID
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
	 * @return parsed integer or -1 */
	private int integer(String value) {
		try {
			return Integer.parseInt(value);
		}
		catch (NumberFormatException invalid) {
			return -1;
		}
	}

	/** @param limit requested page size
	 * @param offset requested offset
	 * @return whether pagination is within supported bounds */
	private boolean validPage(int limit, int offset) {
		return limit >= 1 && limit <= 100 && offset >= 0;
	}

	/** @param request current HTTP request
	 * @return invalid pagination response */
	private ResponseEntity<?> invalidPage(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Provide a limit from 1 to 100 and a nonnegative offset");
	}

	/** @param request current HTTP request
	 * @return invalid identifier response */
	private ResponseEntity<?> invalidIdentifier(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_CITIZEN_IDENTIFIER", "Provide valid UUIDs for this request");
	}

	/** @param request current HTTP request
	 * @param status error status
	 * @param code stable code
	 * @param message safe description
	 * @return standard error envelope */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param phoneNumber registration phone
	 * @param fullName citizen's submitted name
	 * @param email registration email
	 * @param password initial password
	 * @param villageId selected Village */
	public record Registration(String phoneNumber, String fullName, String email, String password, String villageId) {
		/** @return diagnostics with credentials redacted */
		@Override
		public String toString() {
			return "CitizenRegistration[redacted]";
		}
	}

	/** @param username legacy username
	 * @param password existing password
	 * @param phoneNumber new phone identifier
	 * @param fullName citizen's submitted name
	 * @param email new email identifier
	 */
	public record LegacyRegistration(String username, String password, String phoneNumber, String fullName, String email) {
		/** @return diagnostics with credentials redacted */
		@Override
		public String toString() {
			return "LegacyCitizenRegistration[redacted]";
		}
	}

	/** @param email citizen login email
	 * @param phoneNumber citizen login phone
	 * @param password submitted credential */
	public record Login(String email, String phoneNumber, String password) {
		/** @return diagnostics with credentials redacted */
		@Override
		public String toString() {
			return "CitizenLogin[redacted]";
		}
	}

	/** @param villageId selected Village UUID */
	public record VillageInput(String villageId) {}

	/** @param publicName reviewed public display name
	 * @param publicSummary optional public description
	 * @param published public visibility setting
	 * @param bookingEnabled permission to offer booking prechecks */
	public record Publication(String publicName, String publicSummary, Boolean published, Boolean bookingEnabled) {}
}
