package com.digitalvillage.shared.error;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import com.digitalvillage.shared.logging.CorrelationIdFilter;

/**
 * Verifies deterministic construction of API error envelopes.
 */
class ApiErrorFactoryTest {

	/**
	 * Clears MDC state after each test.
	 */
	@AfterEach
	void clearMdc() {
		MDC.clear();
	}

	/**
	 * Confirms status, path, timestamp, and correlation fields are populated.
	 */
	@Test
	void createsStandardErrorEnvelope() {
		Instant timestamp = Instant.parse("2026-12-26T12:00:00Z");
		ApiErrorFactory factory = new ApiErrorFactory(Clock.fixed(timestamp, ZoneOffset.UTC));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/example");
		MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY, "test-correlation");

		ApiErrorResponse response = factory.create(
				request,
				HttpStatus.BAD_REQUEST,
				"INVALID_REQUEST",
				"Invalid request",
				List.of());

		assertEquals(timestamp, response.timestamp());
		assertEquals(400, response.status());
		assertEquals("/api/v1/example", response.path());
		assertEquals("test-correlation", response.correlationId());
	}

}
