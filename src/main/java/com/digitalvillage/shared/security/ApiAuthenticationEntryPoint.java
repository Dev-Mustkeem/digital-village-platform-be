package com.digitalvillage.shared.security;

import java.io.IOException;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import com.digitalvillage.shared.error.ApiErrorFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes the standard API error envelope for unauthenticated requests.
 */
@Component
public final class ApiAuthenticationEntryPoint implements AuthenticationEntryPoint {

	private final ApiErrorFactory errorFactory;
	private final ObjectMapper objectMapper;

	/**
	 * Creates the authentication entry point.
	 *
	 * @param errorFactory standard error response factory
	 * @param objectMapper configured JSON serializer
	 */
	public ApiAuthenticationEntryPoint(ApiErrorFactory errorFactory, ObjectMapper objectMapper) {
		this.errorFactory = errorFactory;
		this.objectMapper = objectMapper;
	}

	/**
	 * Writes an HTTP 401 response.
	 *
	 * @param request failed request
	 * @param response current response
	 * @param authenticationException authentication failure
	 * @throws IOException when the response cannot be written
	 */
	@Override
	public void commence(
			HttpServletRequest request,
			HttpServletResponse response,
			AuthenticationException authenticationException) throws IOException {
		response.setStatus(HttpStatus.UNAUTHORIZED.value());
		response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		objectMapper.writeValue(
				response.getOutputStream(),
				errorFactory.create(
						request,
						HttpStatus.UNAUTHORIZED,
						"AUTHENTICATION_REQUIRED",
						"Authentication is required",
						List.of()));
	}

}
