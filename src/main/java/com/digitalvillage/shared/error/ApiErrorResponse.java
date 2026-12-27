package com.digitalvillage.shared.error;

import java.time.Instant;
import java.util.List;

/**
 * Defines the stable error envelope returned by the HTTP API.
 *
 * @param timestamp time at which the error response was created
 * @param status HTTP status code
 * @param code stable machine-readable error code
 * @param message safe client-facing summary
 * @param path request path that failed
 * @param correlationId request correlation identifier
 * @param fieldErrors field-level validation failures
 */
public record ApiErrorResponse(
		Instant timestamp,
		int status,
		String code,
		String message,
		String path,
		String correlationId,
		List<FieldValidationError> fieldErrors) {

	/**
	 * Creates an immutable error response.
	 */
	public ApiErrorResponse {
		fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
	}

}
