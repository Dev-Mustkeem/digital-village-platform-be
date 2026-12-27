package com.digitalvillage.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.digitalvillage.shared.logging.CorrelationIdFilter;

/**
 * Verifies health exposure, default security, and correlation propagation.
 */
@AutoConfigureMockMvc
class HealthAndSecurityIntegrationTest extends AbstractPostgreSqlIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	/**
	 * Confirms the aggregate health endpoint is anonymously accessible.
	 *
	 * @throws Exception when MockMvc cannot execute the request
	 */
	@Test
	void exposesHealthEndpoint() throws Exception {
		mockMvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"));
	}

	/**
	 * Confirms database-backed readiness is available anonymously.
	 *
	 * @throws Exception when MockMvc cannot execute the request
	 */
	@Test
	void exposesReadinessEndpoint() throws Exception {
		mockMvc.perform(get("/actuator/health/readiness"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"));
	}

	/**
	 * Confirms all non-health application paths require authentication.
	 *
	 * @throws Exception when MockMvc cannot execute the request
	 */
	@Test
	void protectsApplicationRoutesByDefault() throws Exception {
		mockMvc.perform(get("/api/v1/unimplemented"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
	}

	/**
	 * Confirms a safe client correlation identifier is propagated.
	 *
	 * @throws Exception when MockMvc cannot execute the request
	 */
	@Test
	void propagatesCorrelationIdentifier() throws Exception {
		mockMvc.perform(get("/actuator/health")
				.header(CorrelationIdFilter.CORRELATION_ID_HEADER, "foundation-test-123"))
				.andExpect(status().isOk())
				.andExpect(header().string(
						CorrelationIdFilter.CORRELATION_ID_HEADER,
						"foundation-test-123"));
	}

}
