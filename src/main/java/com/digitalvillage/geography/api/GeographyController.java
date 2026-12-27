package com.digitalvillage.geography.api;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.geography.infrastructure.GeographyReader;
import com.digitalvillage.geography.infrastructure.GeographyReader.Level;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.shared.error.ApiErrorFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Provides authenticated and scoped geography reads. */
@RestController
public class GeographyController {

	private static final Pattern UUID_FORMAT = Pattern.compile(
			"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
	private final GeographyReader geography;
	private final ApiErrorFactory errors;

	/**
	 * @param geography scoped geography reader
	 * @param errors standard HTTP error factory
	 */
	public GeographyController(GeographyReader geography, ApiErrorFactory errors) {
		this.geography = geography;
		this.errors = errors;
	}

	/**
	 * Reads a visible village or returns the same 404 for all concealed cases.
	 *
	 * @param villageId requested village UUID
	 * @param principal verified account and read scopes
	 * @param request HTTP request used for the error envelope
	 * @return village DTO or a safe HTTP error
	 */
	@GetMapping("/api/v1/villages/{villageId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<?> getVillage(@PathVariable String villageId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		if (!UUID_FORMAT.matcher(villageId).matches()) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PATH_PARAMETER", "Village identifier must be a UUID");
		}
		if (principal != null) {
			var village = geography.findVillage(UUID.fromString(villageId), principal.scopes());
			if (village.isPresent()) {
				return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(village.get());
			}
		}
		return error(request, HttpStatus.NOT_FOUND, "VILLAGE_NOT_FOUND", "Village not found");
	}

	/**
	 * @param collection requested geography collection
	 * @param limitText maximum page size
	 * @param offsetText number of visible records to skip
	 * @param principal authenticated caller with verified read scopes
	 * @param request HTTP request used for errors
	 * @return scoped geography page or a pagination error
	 */
	@GetMapping("/api/v1/{collection:states|districts|talukas|villages}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<?> listGeography(@PathVariable String collection,
			@RequestParam(name = "limit", defaultValue = "20") String limitText,
			@RequestParam(name = "offset", defaultValue = "0") String offsetText,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		int limit;
		int offset;
		try {
			limit = Integer.parseInt(limitText);
			offset = Integer.parseInt(offsetText);
		}
		catch (NumberFormatException invalid) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Expected integer limit and offset");
		}
		if (limit < 1 || limit > 100 || offset < 0) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
					"Limit must be 1 to 100 and offset must be nonnegative");
		}
		Level level = switch (collection) {
			case "states" -> Level.STATE;
			case "districts" -> Level.DISTRICT;
			case "talukas" -> Level.TALUKA;
			case "villages" -> Level.VILLAGE;
			default -> throw new IllegalStateException("Unsupported geography collection");
		};
		var scopes = principal == null ? List.<GeographyReadPrincipal.Scope>of() : principal.scopes();
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(geography.list(level, scopes, limit, offset));
	}

	/**
	 * @param request HTTP request
	 * @param status client error status
	 * @param code stable error code
	 * @param message safe error message
	 * @return error response with caching disabled
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}
}
