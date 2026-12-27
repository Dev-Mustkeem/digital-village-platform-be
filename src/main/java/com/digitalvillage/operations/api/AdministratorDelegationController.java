package com.digitalvillage.operations.api;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning.Delegation;
import com.digitalvillage.identityaccess.application.CredentialRules;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.operations.AdministratorDelegation;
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
import org.springframework.web.bind.annotation.RestController;

/** Exposes approved immediate-child administrator delegation operations. */
@RestController
public class AdministratorDelegationController {
	private final AdministratorDelegation delegation;
	private final ApiErrorFactory errors;

	/** @param delegation transactional delegation coordinator
	 * @param errors standard API error factory
	 */
	public AdministratorDelegationController(AdministratorDelegation delegation, ApiErrorFactory errors) {
		this.delegation = delegation;
		this.errors = errors;
	}

	/** @param stateId requested State UUID
	 * @param body proposed administrator email and role
	 * @param principal authenticated account
	 * @param request current HTTP request
	 * @return created account and first-use credential or a safe error
	 */
	@PostMapping(path = "/api/v1/states/{stateId}/admins", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> provisionState(@PathVariable String stateId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return provision(Delegation.STATE, stateId, body, principal, request);
	}

	/**
	 * @param districtId requested District UUID
	 * @param body proposed administrator email and role
	 * @param principal authenticated account
	 * @param request current HTTP request
	 * @return created account and first-use credential or a safe error
	 */
	@PostMapping(path = "/api/v1/districts/{districtId}/admins", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> provisionDistrict(@PathVariable String districtId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return provision(Delegation.DISTRICT, districtId, body, principal, request);
	}

	/** @param talukaId requested Taluka UUID
	 * @param body proposed administrator email and role
	 * @param principal authenticated account
	 * @param request current HTTP request
	 * @return created account and first-use credential or a safe error
	 */
	@PostMapping(path = "/api/v1/talukas/{talukaId}/admins", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> provisionTaluka(@PathVariable String talukaId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return provision(Delegation.TALUKA, talukaId, body, principal, request);
	}

	/** @param villageId requested Village UUID
	 * @param body proposed administrator email and role
	 * @param principal authenticated account
	 * @param request current HTTP request
	 * @return created account and first-use credential or a safe error
	 */
	@PostMapping(path = "/api/v1/villages/{villageId}/admins", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> provisionVillage(@PathVariable String villageId, @RequestBody Input body,
			@AuthenticationPrincipal GeographyReadPrincipal principal, HttpServletRequest request) {
		return provision(Delegation.VILLAGE, villageId, body, principal, request);
	}

	/** @param step approved delegation level
	 * @param targetId requested geography UUID
	 * @param body proposed administrator email and role
	 * @param principal authenticated account
	 * @param request current HTTP request
	 * @return created account and first-use credential or a safe error
	 */
	private ResponseEntity<?> provision(Delegation step, String targetId, Input body,
			GeographyReadPrincipal principal, HttpServletRequest request) {
		UUID target;
		String email;
		try {
			target = UUID.fromString(targetId);
			if (!target.toString().equalsIgnoreCase(targetId) || body.email() == null
					|| body.email().length() > 254 || body.role() == null || body.role().isBlank()) {
				return invalid(request);
			}
			email = CredentialRules.email(body.email());
		}
		catch (IllegalArgumentException malformed) {
			return invalid(request);
		}
		var result = delegation.provision(step, principal.accountId(), target, email, body.role(),
				CorrelationIdFilter.currentId());
		String level = step.targetScope().name();
		String label = level.charAt(0) + level.substring(1).toLowerCase(Locale.ROOT);
		return switch (result.outcome()) {
			case CREATED -> ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
					.body(new Created(result.credential().accountId(), email, step.targetRole(),
							step == Delegation.STATE ? target : null,
							step == Delegation.DISTRICT ? target : null, step == Delegation.TALUKA ? target : null,
							step == Delegation.VILLAGE ? target : null, true,
							result.credential().temporaryPassword()));
			case FORBIDDEN -> error(request, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access is denied");
			case TARGET_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, level + "_NOT_FOUND", label + " not found");
			case EMAIL_CONFLICT -> error(request, HttpStatus.CONFLICT, "ADMIN_ACCOUNT_CONFLICT",
					"An account already exists for this email");
		};
	}

	/** @param request current HTTP request
	 * @return standard validation error
	 */
	private ResponseEntity<?> invalid(HttpServletRequest request) {
		return error(request, HttpStatus.BAD_REQUEST, "INVALID_ADMIN_PROVISIONING_INPUT",
				"Provide a valid geography UUID, email and role");
	}

	/** @param request current HTTP request
	 * @param status response status
	 * @param code stable error code
	 * @param message safe client message
	 * @return standard API error
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
				.body(errors.create(request, status, code, message, List.of()));
	}

	/** @param email new administrator login email
	 * @param role requested role, which must match the endpoint's approved child role
	 */
	public record Input(String email, String role) {}

	/** @param accountId newly created account UUID
	 * @param email normalized login email
	 * @param role assigned role
	 * @param stateId granted State or null
	 * @param districtId granted District or null
	 * @param talukaId granted Taluka or null
	 * @param villageId granted Village or null
	 * @param passwordChangeRequired whether activation is required before login
	 * @param temporaryPassword one-time disclosure of the initial credential
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Created(UUID accountId, String email, String role, UUID stateId, UUID districtId, UUID talukaId, UUID villageId,
			boolean passwordChangeRequired, String temporaryPassword) {
		/** @return diagnostics without the temporary credential */
		@Override
		public String toString() {
			return "Created[accountId=" + accountId + ", role=" + role + "]";
		}
	}
}
