package com.digitalvillage.shared.security;

import java.io.IOException;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.digitalvillage.shared.error.ApiErrorFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes the standard API error envelope for forbidden requests.
 */
@Component
public final class ApiAccessDeniedHandler implements AccessDeniedHandler {

	private final ApiErrorFactory errorFactory;
	private final ObjectMapper objectMapper;

	/**
	 * Creates the access-denied handler.
	 *
	 * @param errorFactory standard error response factory
	 * @param objectMapper configured JSON serializer
	 */
	public ApiAccessDeniedHandler(ApiErrorFactory errorFactory, ObjectMapper objectMapper) {
		this.errorFactory = errorFactory;
		this.objectMapper = objectMapper;
	}

	/**
	 * Writes an HTTP 403 response.
	 *
	 * @param request failed request
	 * @param response current response
	 * @param accessDeniedException authorization failure
	 * @throws IOException when the response cannot be written
	 */
	@Override
	public void handle(
			HttpServletRequest request,
			HttpServletResponse response,
			AccessDeniedException accessDeniedException) throws IOException {
		response.setStatus(HttpStatus.FORBIDDEN.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		objectMapper.writeValue(
				response.getOutputStream(),
				errorFactory.create(
						request,
						HttpStatus.FORBIDDEN,
						"ACCESS_DENIED",
						"Access is denied",
						List.of()));
	}

}
