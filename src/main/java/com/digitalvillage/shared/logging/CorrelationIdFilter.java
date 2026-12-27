package com.digitalvillage.shared.logging;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Propagates a validated request correlation identifier through logs and responses.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class CorrelationIdFilter extends OncePerRequestFilter {

	/** Standard HTTP header used for correlation identifiers. */
	public static final String CORRELATION_ID_HEADER = "X-Correlation-ID";

	/** MDC key included in structured application logs. */
	public static final String CORRELATION_ID_MDC_KEY = "correlationId";

	private static final Pattern SAFE_CORRELATION_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

	/** @return the filtered request correlation ID or a new ID outside an HTTP request */
	public static String currentId() {
		String id = MDC.get(CORRELATION_ID_MDC_KEY);
		return id == null ? UUID.randomUUID().toString() : id;
	}

	/**
	 * Adds the request correlation identifier to MDC and the response.
	 *
	 * @param request current HTTP request
	 * @param response current HTTP response
	 * @param filterChain remaining servlet filter chain
	 * @throws ServletException when downstream servlet processing fails
	 * @throws IOException when request or response I/O fails
	 */
	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		String correlationId = resolveCorrelationId(request.getHeader(CORRELATION_ID_HEADER));
		MDC.put(CORRELATION_ID_MDC_KEY, correlationId);
		response.setHeader(CORRELATION_ID_HEADER, correlationId);
		try {
			filterChain.doFilter(request, response);
		}
		finally {
			MDC.remove(CORRELATION_ID_MDC_KEY);
		}
	}

	/**
	 * Reuses a safe client identifier or creates a new UUID.
	 *
	 * @param candidate client-provided identifier, which may be {@code null}
	 * @return validated or generated identifier
	 */
	private String resolveCorrelationId(String candidate) {
		if (candidate != null && SAFE_CORRELATION_ID.matcher(candidate).matches()) {
			return candidate;
		}
		return UUID.randomUUID().toString();
	}

}
