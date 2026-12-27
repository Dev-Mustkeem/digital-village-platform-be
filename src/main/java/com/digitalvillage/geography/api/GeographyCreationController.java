package com.digitalvillage.geography.api;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.geography.application.GeographyCreation;
import com.digitalvillage.geography.infrastructure.GeographyReader.Level;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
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

/** Exposes authorized creation of the four canonical geography levels. */
@RestController
@RequestMapping(path = "/api/v1", consumes = MediaType.APPLICATION_JSON_VALUE)
public class GeographyCreationController {
	private static final Pattern CODE_FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,31}");
	private final GeographyCreation creation;
	private final ApiErrorFactory errors;

	/** @param creation transactional Geography service
	 * @param errors standard API error factory
	 */
	public GeographyCreationController(GeographyCreation creation, ApiErrorFactory errors) {
		this.creation = creation;
		this.errors = errors;
	}

	/** @param body State details
	 * @param principal authenticated creator
	 * @param request current HTTP request
	 * @return created State or a safe error
	 */
	@PostMapping("/states")
	public ResponseEntity<?> createState(@RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return create(Level.STATE, null, body, principal, request);
	}

	/** @param stateId parent State UUID
	 * @param body District details
	 * @param principal authenticated creator
	 * @param request current HTTP request
	 * @return created District or a safe error
	 */
	@PostMapping("/states/{stateId}/districts")
	public ResponseEntity<?> createDistrict(@PathVariable String stateId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return create(Level.DISTRICT, stateId, body, principal, request);
	}

	/** @param districtId parent District UUID
	 * @param body Taluka details
	 * @param principal authenticated creator
	 * @param request current HTTP request
	 * @return created Taluka or a safe error
	 */
	@PostMapping("/districts/{districtId}/talukas")
	public ResponseEntity<?> createTaluka(@PathVariable String districtId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return create(Level.TALUKA, districtId, body, principal, request);
	}

	/** @param talukaId parent Taluka UUID
	 * @param body Village details
	 * @param principal authenticated creator
	 * @param request current HTTP request
	 * @return created Village or a safe error
	 */
	@PostMapping("/talukas/{talukaId}/villages")
	public ResponseEntity<?> createVillage(@PathVariable String talukaId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return create(Level.VILLAGE, talukaId, body, principal, request);
	}

	/** @param level node level
	 * @param parentId parent path value, null for State
	 * @param input geography creation details
	 * @param principal authenticated creator
	 * @param request current HTTP request
	 * @return creation result with serialized response or safe error
	 */
	private ResponseEntity<?> create(Level level, String parentId, Input input,
			GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID parent = null;
		if (parentId != null) {
			try {
				parent = UUID.fromString(parentId);
				if (!parent.toString().equalsIgnoreCase(parentId)) {
					return invalidParent(request);
				}
			}
			catch (IllegalArgumentException malformed) {
				return invalidParent(request);
			}
		}
		String code = input.code() == null ? "" : input.code().strip();
		String name = input.name() == null ? "" : input.name().strip();
		if (!CODE_FORMAT.matcher(code).matches() || name.isEmpty() || name.codePointCount(0, name.length()) > 150
				|| name.codePoints().anyMatch(Character::isISOControl)) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_GEOGRAPHY_INPUT", "Provide a valid geography code and name");
		}
		var result = creation.create(level, parent, code.toUpperCase(Locale.ROOT), name, principal.accountId(),
				CorrelationIdFilter.currentId());
		return switch (result.outcome()) {
			case CREATED -> {
				var response = ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore());
				if (level == Level.VILLAGE) {
					response.location(URI.create("/api/v1/villages/" + result.node().id()));
				}
				yield response.body(result.node());
			}
			case PARENT_MISSING -> error(request, HttpStatus.NOT_FOUND, "GEOGRAPHY_PARENT_NOT_FOUND", "Geography parent not found");
			case PARENT_INACTIVE -> error(request, HttpStatus.CONFLICT, "GEOGRAPHY_PARENT_INACTIVE", "Geography parent path is inactive");
			case DUPLICATE_CODE -> error(request, HttpStatus.CONFLICT, "GEOGRAPHY_CODE_CONFLICT", "Geography code already exists");
		};
	}

	/** @param request current HTTP request
	 * @return invalid parent identifier error
	 */
	private ResponseEntity<?> invalidParent(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_PATH_PARAMETER", "Parent identifier must be a UUID");
	}

	/** @param request current HTTP request
	 * @param status response status
	 * @param code stable error code
	 * @param message safe response message
	 * @return standard error response
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param code short geography code
	 * @param name display name
	 */
	public record Input(String code, String name) {}
}
