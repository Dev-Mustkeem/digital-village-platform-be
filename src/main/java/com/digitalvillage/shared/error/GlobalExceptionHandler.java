package com.digitalvillage.shared.error;

import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

/**
 * Maps framework and unexpected exceptions to the standard API error envelope.
 */
@RestControllerAdvice
public final class GlobalExceptionHandler {

	private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	private final ApiErrorFactory errorFactory;

	/**
	 * Creates the global exception handler.
	 *
	 * @param errorFactory standard error response factory
	 */
	public GlobalExceptionHandler(ApiErrorFactory errorFactory) {
		this.errorFactory = errorFactory;
	}

	/**
	 * Handles request-body validation failures.
	 *
	 * @param exception validation exception
	 * @param request failed request
	 * @return bad-request response containing field errors
	 */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiErrorResponse> handleMethodArgumentNotValid(
			MethodArgumentNotValidException exception,
			HttpServletRequest request) {
		List<FieldValidationError> errors = exception.getBindingResult().getFieldErrors().stream()
				.map(error -> new FieldValidationError(
						error.getField(),
						error.getCode() == null ? "INVALID" : error.getCode(),
						error.getDefaultMessage() == null ? "Invalid value" : error.getDefaultMessage()))
				.sorted(Comparator.comparing(FieldValidationError::field))
				.toList();
		return createResponse(request, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", errors);
	}

	/**
	 * Handles method-parameter constraint violations.
	 *
	 * @param exception constraint violation exception
	 * @param request failed request
	 * @return bad-request response containing validation errors
	 */
	@ExceptionHandler(ConstraintViolationException.class)
	public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
			ConstraintViolationException exception,
			HttpServletRequest request) {
		List<FieldValidationError> errors = exception.getConstraintViolations().stream()
				.map(violation -> new FieldValidationError(
						violation.getPropertyPath().toString(),
						violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName(),
						violation.getMessage()))
				.sorted(Comparator.comparing(FieldValidationError::field))
				.toList();
		return createResponse(request, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", errors);
	}

	/**
	 * Handles malformed JSON or incompatible request payloads.
	 *
	 * @param exception message conversion exception
	 * @param request failed request
	 * @return bad-request response
	 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiErrorResponse> handleUnreadableMessage(
			HttpMessageNotReadableException exception,
			HttpServletRequest request) {
		return createResponse(request, HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is malformed", List.of());
	}

	/**
	 * Handles unsupported request media types before the fallback for unexpected errors.
	 *
	 * @param exception media type mismatch and supported media types
	 * @param request failed request
	 * @return unsupported-media-type response with supported types advertised
	 */
	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ResponseEntity<ApiErrorResponse> handleUnsupportedMediaType(
			HttpMediaTypeNotSupportedException exception, HttpServletRequest request) {
		HttpStatus status = HttpStatus.UNSUPPORTED_MEDIA_TYPE;
		return ResponseEntity.status(status).headers(exception.getHeaders())
				.body(errorFactory.create(request, status, "UNSUPPORTED_MEDIA_TYPE",
						"Content-Type is missing or unsupported for this request", List.of()));
	}

	/**
	 * Maps unsupported HTTP methods and preserves the framework's Allow header.
	 *
	 * @param exception unsupported method and allowed methods
	 * @param request failed request
	 * @return method-not-allowed error response
	 */
	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiErrorResponse> handleUnsupportedMethod(
			HttpRequestMethodNotSupportedException exception, HttpServletRequest request) {
		HttpStatus status = HttpStatus.METHOD_NOT_ALLOWED;
		return ResponseEntity.status(status).headers(exception.getHeaders())
				.body(errorFactory.create(request, status, "METHOD_NOT_ALLOWED",
						"HTTP method is not supported for this path", List.of()));
	}

	/**
	 * Handles unexpected failures without leaking implementation details.
	 *
	 * @param exception unexpected exception
	 * @param request failed request
	 * @return internal-server-error response
	 */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiErrorResponse> handleUnexpectedException(
			Exception exception,
			HttpServletRequest request) {
		LOGGER.error("Unhandled request failure", exception);
		return createResponse(
				request,
				HttpStatus.INTERNAL_SERVER_ERROR,
				"INTERNAL_ERROR",
				"An unexpected error occurred",
				List.of());
	}

	/**
	 * Creates an HTTP response from the shared error model.
	 *
	 * @param request failed request
	 * @param status HTTP response status
	 * @param code stable error code
	 * @param message safe error summary
	 * @param fieldErrors field-level errors
	 * @return response entity
	 */
	private ResponseEntity<ApiErrorResponse> createResponse(
			HttpServletRequest request,
			HttpStatus status,
			String code,
			String message,
			List<FieldValidationError> fieldErrors) {
		return ResponseEntity.status(status).body(errorFactory.create(request, status, code, message, fieldErrors));
	}

}
