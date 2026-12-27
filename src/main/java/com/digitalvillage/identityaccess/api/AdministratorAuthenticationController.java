package com.digitalvillage.identityaccess.api;

import java.util.List;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.AdministratorSignIn;
import com.digitalvillage.identityaccess.application.AdministratorSessions;
import com.digitalvillage.identityaccess.application.AdministratorSignIn.Outcome;
import com.digitalvillage.identityaccess.application.CredentialRules;
import com.digitalvillage.shared.error.ApiErrorFactory;
import com.digitalvillage.shared.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes administrator password activation and access-token issuance. */
@RestController
@RequestMapping("/api/v1/auth")
public class AdministratorAuthenticationController {
	private final AdministratorSignIn signIn;
	private final AdministratorSessions sessions;
	private final ApiErrorFactory errors;

	/** @param signIn credential service
	 * @param errors standard API error factory
	 * @param sessions administrator session lifecycle
	 */
	public AdministratorAuthenticationController(AdministratorSignIn signIn, ApiErrorFactory errors,
			AdministratorSessions sessions) {
		this.signIn = signIn;
		this.errors = errors;
		this.sessions = sessions;
	}

	/**
	 * @param body administrator email and current password
	 * @param request originating HTTP request
	 * @return five-minute token or a safe credential error
	 */
	@PostMapping(path = "/login", consumes = "application/json")
	public ResponseEntity<?> login(@RequestBody Login body, HttpServletRequest request) {
		String email = validEmail(body.email(), body.password());
		if (email == null) {
			return error(Outcome.INVALID, request);
		}
		var result = signIn.login(email, body.password(), request.getRemoteAddr());
		if (result.outcome() != Outcome.OK) {
			return error(result.outcome(), request);
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(result.tokens());
	}

	/**
	 * @param body single-use refresh credential
	 * @param request originating request
	 * @return rotated token pair or a generic credential error
	 */
	@PostMapping(path = "/refresh", consumes = "application/json")
	public ResponseEntity<?> refresh(@RequestBody RefreshCredential body, HttpServletRequest request) {
		if (body.refreshToken() == null || body.refreshToken().isBlank()) {
			return missingRefreshCredential(request);
		}
		if (!sessions.available()) {
			return error(Outcome.UNAVAILABLE, request);
		}
		var tokens = sessions.rotate(body.refreshToken(), correlationId());
		if (tokens == null) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
					.body(errors.create(request, HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN",
							"Invalid refresh token", List.of()));
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tokens);
	}

	/**
	 * @param body refresh credential identifying the session
	 * @param request originating request
	 * @return empty success with no disclosure of session state, or a missing-field error
	 */
	@PostMapping(path = "/logout", consumes = "application/json")
	public ResponseEntity<?> logout(@RequestBody RefreshCredential body, HttpServletRequest request) {
		if (body.refreshToken() == null || body.refreshToken().isBlank()) {
			return missingRefreshCredential(request);
		}
		sessions.logout(body.refreshToken(), correlationId());
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	/** @param request request missing the required refresh credential
	 * @return a standard bad-request response
	 */
	private ResponseEntity<?> missingRefreshCredential(HttpServletRequest request) {
		return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
				.body(errors.create(request, HttpStatus.BAD_REQUEST, "REFRESH_TOKEN_REQUIRED",
						"Provide refreshToken in the JSON request body", List.of()));
	}

	/** @return request correlation ID for the security event */
	private String correlationId() {
		String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
		return id == null ? UUID.randomUUID().toString() : id;
	}

	/** @param refreshToken opaque session credential */
	public record RefreshCredential(String refreshToken) {
		/** @return redacted diagnostics */
		@Override
		public String toString() {
			return "RefreshCredential[redacted]";
		}
	}

	/**
	 * @param body email, initial password and replacement
	 * @param request originating HTTP request
	 * @return empty success response or a safe credential error
	 */
	@PostMapping(path = "/initial-password", consumes = "application/json")
	public ResponseEntity<?> initialPassword(@RequestBody InitialPassword body, HttpServletRequest request) {
		String email = validEmail(body.email(), body.initialPassword());
		if (email == null || body.newPassword() == null || body.newPassword().length() > 128) {
			return error(Outcome.INVALID, request);
		}
		Outcome result = signIn.changeInitialPassword(email, body.initialPassword(), body.newPassword(), request.getRemoteAddr());
		return result == Outcome.OK ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
				: error(result, request);
	}

	/** @param email submitted identifier
	 * @param password submitted credential
	 * @return normalized identifier or null for invalid input
	 */
	private String validEmail(String email, String password) {
		if (email == null || email.length() > 254 || password == null || password.isEmpty() || password.length() > 128) {
			return null;
		}
		try {
			return CredentialRules.email(email);
		}
		catch (IllegalArgumentException exception) {
			return null;
		}
	}

	/** @param result credential outcome
	 * @param request current request
	 * @return standard error response
	 */
	private ResponseEntity<?> error(Outcome result, HttpServletRequest request) {
		HttpStatus status = switch (result) {
			case CHANGE_REQUIRED -> HttpStatus.FORBIDDEN;
			case INVALID_REPLACEMENT -> HttpStatus.BAD_REQUEST;
			case LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
			case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
			default -> HttpStatus.UNAUTHORIZED;
		};
		String code = switch (result) {
			case CHANGE_REQUIRED -> "PASSWORD_CHANGE_REQUIRED";
			case INVALID_REPLACEMENT -> "PASSWORD_POLICY_VIOLATION";
			case LIMITED -> "TOO_MANY_ATTEMPTS";
			case UNAVAILABLE -> "TOKEN_ISSUANCE_UNAVAILABLE";
			default -> "INVALID_CREDENTIALS";
		};
		String message = switch (result) {
			case CHANGE_REQUIRED -> "Change your initial password before signing in";
			case INVALID_REPLACEMENT -> "Choose a different password with 15 to 128 characters";
			case LIMITED -> "Too many attempts. Try again later";
			case UNAVAILABLE -> "Token issuance is unavailable";
			default -> "Invalid credentials";
		};
		var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
		if (result == Outcome.LIMITED) {
			response.header("Retry-After", "300");
		}
		return response.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param email login email
	 * @param password current password
	 */
	public record Login(String email, String password) {
		/** @return a safe representation without submitted credentials */
		@Override
		public String toString() {
			return "Login[redacted]";
		}
	}

	/** @param email login email
	 * @param initialPassword temporary password
	 * @param newPassword replacement password
	 */
	public record InitialPassword(String email, String initialPassword, String newPassword) {
		/** @return a safe representation without submitted credentials */
		@Override
		public String toString() {
			return "InitialPassword[redacted]";
		}
	}
}
