package com.digitalvillage.operations.api;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.digitalvillage.identityaccess.application.CredentialRules;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.ProviderManagement;
import com.digitalvillage.operations.ProviderManagement.Outcome;
import com.digitalvillage.provider.application.ProviderDirectory.Registration;
import com.digitalvillage.provider.application.ProviderDirectory.Status;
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
import org.springframework.web.bind.annotation.RestController;

/** Exposes verified Provider onboarding, activation and scoped profile reads. */
@RestController
@RequestMapping("/api/v1/providers")
public class ProviderManagementController {
	private static final Pattern AUTHORITY = Pattern.compile("[A-Z]{2}-[A-Z0-9][A-Z0-9-]{0,28}");
	private static final Pattern REGISTRATION = Pattern.compile("[A-Z0-9][A-Z0-9./-]{0,63}");
	private static final Pattern PHONE = Pattern.compile("\\+[1-9][0-9]{7,14}");
	private final ProviderManagement management;
	private final ApiErrorFactory errors;

	/** @param management Provider use-case coordinator
	 * @param errors standard API error factory
	 */
	public ProviderManagementController(ProviderManagement management, ApiErrorFactory errors) {
		this.management = management;
		this.errors = errors;
	}

	/** @param input provider registration and nominated owner
	 * @param principal authenticated actor
	 * @param request current HTTP request
	 * @return pending provider profile or a safe error
	 */
	@PostMapping(path = "/onboarding", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> onboard(@RequestBody Registration input,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		Registration normalized;
		try {
			normalized = normalize(input);
		}
		catch (IllegalArgumentException invalid) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_PROVIDER_INPUT", "Provide valid registration and contact details");
		}
		var result = management.onboard(principal.accountId(), normalized, CorrelationIdFilter.currentId());
		if (result.outcome() != Outcome.OK) {
			return outcomeError(request, result.outcome());
		}
		return ResponseEntity.created(URI.create("/api/v1/providers/" + result.value().id()))
				.cacheControl(CacheControl.noStore()).body(result.value());
	}

	/** @param providerId requested provider UUID
	 * @param principal authenticated verifier
	 * @param request current HTTP request
	 * @return activated provider identity and one-time owner credential, or a safe error
	 */
	@PostMapping("/{providerId}/activate")
	public ResponseEntity<?> activate(@PathVariable String providerId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = providerId(providerId);
		if (provider == null) {
			return invalidId(request);
		}
		var result = management.activate(principal.accountId(), provider, CorrelationIdFilter.currentId());
		if (result.outcome() != Outcome.OK) {
			return outcomeError(request, result.outcome());
		}
		var activation = result.value();
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(new Activated(activation.providerId(), Status.ACTIVE, activation.owner().accountId(),
						activation.ownerEmail(), true, activation.owner().temporaryPassword()));
	}

	/** @param providerId requested provider UUID
	 * @param principal authenticated actor
	 * @param request current HTTP request
	 * @return visible profile or an indistinguishable not-found error
	 */
	@GetMapping("/{providerId}")
	public ResponseEntity<?> read(@PathVariable String providerId,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID provider = providerId(providerId);
		if (provider == null) {
			return invalidId(request);
		}
		var profile = management.read(principal.accountId(), provider);
		return profile == null ? outcomeError(request, Outcome.NOT_FOUND)
				: ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profile);
	}

	/** @param input untrusted onboarding fields
	 * @return normalized and validated onboarding fields
	 * @throws IllegalArgumentException if a required field is absent or malformed
	 */
	private Registration normalize(Registration input) {
		String authority = required(input.registrationAuthority(), 32).toUpperCase(Locale.ROOT);
		String number = required(input.registrationNumber(), 64).toUpperCase(Locale.ROOT);
		String phone = input.contactPhone() == null ? null : input.contactPhone().strip();
		if (!AUTHORITY.matcher(authority).matches() || !REGISTRATION.matcher(number).matches()
				|| (phone != null && !PHONE.matcher(phone).matches())) {
			throw new IllegalArgumentException("Invalid provider registration or phone");
		}
		return new Registration(required(input.legalName(), 160), authority, number, required(input.contactName(), 120),
				CredentialRules.email(required(input.contactEmail(), 254)), phone,
				CredentialRules.email(required(input.ownerEmail(), 254)));
	}

	/** @param input submitted field value
	 * @param maximum maximum trimmed length
	 * @return trimmed field
	 * @throws IllegalArgumentException if invalid
	 */
	private String required(String input, int maximum) {
		if (input == null || input.isBlank()) {
			throw new IllegalArgumentException("Missing provider field");
		}
		String value = input.strip();
		if (value.codePointCount(0, value.length()) > maximum || value.codePoints().anyMatch(Character::isISOControl)) {
			throw new IllegalArgumentException("Invalid provider field");
		}
		return value;
	}

	/** @param text submitted path value
	 * @return canonical UUID or null for invalid input
	 */
	private UUID providerId(String text) {
		try {
			UUID id = UUID.fromString(text);
			return id.toString().equalsIgnoreCase(text) ? id : null;
		}
		catch (IllegalArgumentException malformed) {
			return null;
		}
	}

	/** @param request current request
	 * @return invalid identifier response
	 */
	private ResponseEntity<?> invalidId(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_PATH_PARAMETER", "Provider identifier must be a UUID");
	}

	/** @param request current request
	 * @param outcome unsuccessful operation result
	 * @return standardized error response
	 * @throws IllegalArgumentException if called for success
	 */
	private ResponseEntity<?> outcomeError(HttpServletRequest request, Outcome outcome) {
		return switch (outcome) {
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, "PROVIDER_NOT_FOUND", "Provider not found");
			case REGISTRATION_CONFLICT -> error(request, HttpStatus.CONFLICT, "PROVIDER_REGISTRATION_CONFLICT",
					"Provider registration already exists");
			case STATE_CONFLICT -> error(request, HttpStatus.CONFLICT, "PROVIDER_STATE_CONFLICT",
					"Only a pending provider can be activated");
			case OWNER_CONFLICT -> error(request, HttpStatus.CONFLICT, "PROVIDER_OWNER_ACCOUNT_CONFLICT",
					"Nominate an email that is not already registered");
			case OK -> throw new IllegalArgumentException("Success has no error response");
		};
	}

	/** @param request current request
	 * @param status HTTP status
	 * @param code stable API error code
	 * @param message safe public message
	 * @return shared API error envelope
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param providerId provider ID
	 * @param status updated lifecycle state
	 * @param ownerAccountId new Identity account
	 * @param ownerEmail owner login email
	 * @param passwordChangeRequired first-use activation flag
	 * @param temporaryPassword one-time credential
	 */
	public record Activated(UUID providerId, Status status, UUID ownerAccountId, String ownerEmail,
			boolean passwordChangeRequired, String temporaryPassword) {
		/** @return diagnostic representation without credential material */
		@Override
		public String toString() {
			return "Activated[providerId=" + providerId + ", status=" + status + "]";
		}
	}
}
