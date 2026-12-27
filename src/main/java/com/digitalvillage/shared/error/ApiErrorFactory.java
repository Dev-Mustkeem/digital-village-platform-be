package com.digitalvillage.shared.error;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.digitalvillage.shared.logging.CorrelationIdFilter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Creates consistent API error envelopes for MVC and security failures.
 */
@Component
public final class ApiErrorFactory {

	private final Clock clock;

	/**
	 * Creates a factory using the system UTC clock.
	 */
	public ApiErrorFactory() {
		this(Clock.systemUTC());
	}

	/**
	 * Creates a factory with an explicit clock for deterministic testing.
	 *
	 * @param clock clock used to timestamp responses
	 */
	ApiErrorFactory(Clock clock) {
		this.clock = clock;
	}

	/**
	 * Creates an API error envelope.
	 *
	 * @param request failed HTTP request
	 * @param status response status
	 * @param code stable machine-readable error code
	 * @param message safe client-facing summary
	 * @param fieldErrors field-level validation failures
	 * @return immutable error response
	 */
	public ApiErrorResponse create(
			HttpServletRequest request,
			HttpStatus status,
			String code,
			String message,
			List<FieldValidationError> fieldErrors) {
		String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
		if (correlationId == null) {
			correlationId = request.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
		}
		return new ApiErrorResponse(
				Instant.now(clock),
				status.value(),
				code,
				message,
				request.getRequestURI(),
				correlationId,
				fieldErrors);
	}

}
