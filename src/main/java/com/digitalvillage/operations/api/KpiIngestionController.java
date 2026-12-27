package com.digitalvillage.operations.api;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import com.digitalvillage.kpi.application.KpiObservation;
import com.digitalvillage.operations.KpiIngestion;
import com.digitalvillage.operations.KpiIngestion.Outcome;
import com.digitalvillage.shared.error.ApiErrorFactory;
import com.digitalvillage.shared.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticates service API keys before reading bounded ingestion bodies or receipts. */
@RestController
@RequestMapping("/api/v1/integrations/services/{serviceCode}")
public class KpiIngestionController {
	private static final Logger LOG = LoggerFactory.getLogger(KpiIngestionController.class);
	private final KpiIngestion ingestion;
	private final KpiObservation observations;
	private final ApiErrorFactory errors;

	/** @param ingestion credential and persistence coordinator
	 * @param observations bounded observation parser
	 * @param errors standard error factory
	 */
	public KpiIngestionController(KpiIngestion ingestion, KpiObservation observations, ApiErrorFactory errors) {
		this.ingestion = ingestion;
		this.observations = observations;
		this.errors = errors;
	}

	/** @param serviceCode service code named by the provider
	 * @param authorization API-key authorization header
	 * @param request HTTP request including its raw JSON body
	 * @return original or new acceptance receipt, or a safe error
	 */
	@PostMapping(path = "/kpi-readings", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> ingest(@PathVariable String serviceCode,
			@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization, HttpServletRequest request) {
		var admission = ingestion.admit(authorization, serviceCode);
		if (admission.outcome() != Outcome.OK) {
			return rejected(request, admission.outcome());
		}
		if (request.getContentLengthLong() > KpiObservation.MAX_BODY_BYTES) {
			return error(request, HttpStatus.CONTENT_TOO_LARGE, "KPI_BODY_TOO_LARGE", "Maximum request size is 64 KiB");
		}
		byte[] body;
		try {
			body = request.getInputStream().readNBytes(KpiObservation.MAX_BODY_BYTES + 1);
		}
		catch (IOException unreadable) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_ENVELOPE", "Could not read the observation");
		}
		if (body.length > KpiObservation.MAX_BODY_BYTES) {
			return error(request, HttpStatus.CONTENT_TOO_LARGE, "KPI_BODY_TOO_LARGE", "Maximum request size is 64 KiB");
		}
		var input = observations.parse(body);
		if (input == null) {
			return error(request, HttpStatus.BAD_REQUEST, "INVALID_KPI_ENVELOPE", "Provide a valid schema version 1 observation");
		}
		var result = ingestion.accept(admission.scope(), input, CorrelationIdFilter.currentId());
		if (result.outcome() != Outcome.OK) {
			return rejected(request, result.outcome());
		}
		var response = ResponseEntity.accepted().cacheControl(CacheControl.noStore());
		if (result.replayed()) {
			response.header("Idempotency-Replayed", "true");
		}
		return response.body(result.receipt());
	}

	/** @param serviceCode service code named by the provider
	 * @param receiptId requested receipt UUID
	 * @param authorization API-key authorization header
	 * @param request current HTTP request
	 * @return receipt belonging to the key scope or a safe failure
	 */
	@GetMapping("/kpi-receipts/{receiptId}")
	public ResponseEntity<?> receipt(@PathVariable String serviceCode, @PathVariable String receiptId,
			@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization, HttpServletRequest request) {
		var admission = ingestion.admit(authorization, serviceCode);
		if (admission.outcome() != Outcome.OK) {
			return rejected(request, admission.outcome());
		}
		UUID id;
		try {
			id = UUID.fromString(receiptId);
			if (!id.toString().equalsIgnoreCase(receiptId)) {
				return rejected(request, Outcome.RECEIPT_NOT_FOUND);
			}
		}
		catch (IllegalArgumentException malformed) {
			return rejected(request, Outcome.RECEIPT_NOT_FOUND);
		}
		var result = ingestion.receipt(admission.scope(), id);
		return result.outcome() == Outcome.OK ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.receipt())
				: rejected(request, result.outcome());
	}

	/** @param request current HTTP request
	 * @param outcome safe failure reason
	 * @return standardized integration error
	 */
	private ResponseEntity<?> rejected(HttpServletRequest request, Outcome outcome) {
		return switch (outcome) {
			case UNAUTHORIZED -> error(request, HttpStatus.UNAUTHORIZED, "INVALID_INTEGRATION_KEY", "A valid service API key is required");
			case RATE_LIMITED -> error(request, HttpStatus.TOO_MANY_REQUESTS, "KPI_RATE_LIMITED", "Service rate limit reached");
			case TIMESTAMP_OUTSIDE_WINDOW -> error(request, HttpStatus.BAD_REQUEST, outcome.name(),
					"recordedAt must be within the last seven days or at most five minutes ahead");
			case ASSET_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, outcome.name(), "Asset not found in this service");
			case RECEIPT_NOT_FOUND -> error(request, HttpStatus.NOT_FOUND, outcome.name(), "Receipt not found in this service");
			case ACTIVE_COVERAGE_REQUIRED -> error(request, HttpStatus.CONFLICT, "ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED",
					"Asset requires active Village coverage for this service");
			case IDEMPOTENCY_CONFLICT -> error(request, HttpStatus.CONFLICT, outcome.name(),
					"Idempotency key was already used with another observation");
			case REQUIRED_KPI_MISSING -> error(request, HttpStatus.UNPROCESSABLE_CONTENT, outcome.name(),
					"An effective required KPI value is missing");
			case INVALID_KPI_VALUE -> error(request, HttpStatus.UNPROCESSABLE_CONTENT, outcome.name(),
					"A value does not satisfy the effective KPI type or validation rules");
			case KPI_UNIT_MISMATCH -> error(request, HttpStatus.UNPROCESSABLE_CONTENT, outcome.name(),
					"An asserted unit does not match the effective KPI unit");
			case KPI_NOT_EFFECTIVE -> error(request, HttpStatus.UNPROCESSABLE_CONTENT, outcome.name(),
					"A KPI code has no policy effective at recordedAt");
			case OK -> throw new IllegalArgumentException("An acceptance is not a rejection");
		};
	}

	/** @param request current HTTP request
	 * @param status error status
	 * @param code stable diagnostic code
	 * @param message safe error message
	 * @return standard response with appropriate integration headers
	 */
	private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String code, String message) {
		var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
		if (status == HttpStatus.UNAUTHORIZED) {
			response.header(HttpHeaders.WWW_AUTHENTICATE, "ApiKey");
		}
		else if (status == HttpStatus.TOO_MANY_REQUESTS) {
			response.header(HttpHeaders.RETRY_AFTER, "60");
		}
		else {
			LOG.info("KPI integration request rejected code={} correlationId={}", code, CorrelationIdFilter.currentId());
		}
		return response.body(errors.create(request, status, code, message, List.of()));
	}
}
