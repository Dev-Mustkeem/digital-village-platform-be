package com.digitalvillage.shared.error;

/**
 * Describes one request-field validation failure.
 *
 * @param field rejected request field
 * @param code stable validation code
 * @param message safe client-facing description
 */
public record FieldValidationError(String field, String code, String message) {
}
