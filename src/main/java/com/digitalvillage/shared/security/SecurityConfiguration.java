package com.digitalvillage.shared.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

/**
 * Applies body-based credentials to account operations and bearer authentication to protected APIs.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableMethodSecurity
public class SecurityConfiguration {

	/**
	 * Configures public health and credential routes alongside protected API routes.
	 *
	 * @param http Spring Security HTTP configuration
	 * @param authenticationEntryPoint standard unauthenticated-response handler
	 * @param accessDeniedHandler standard forbidden-response handler
	 * @param sessionAuthentication validates current sessions and resolves authorization grants
	 * @return configured security filter chain
	 * @throws Exception when Spring Security cannot build the filter chain
	 */
	@Bean
	SecurityFilterChain apiSecurityFilterChain(
			HttpSecurity http,
			ApiAuthenticationEntryPoint authenticationEntryPoint,
			ApiAccessDeniedHandler accessDeniedHandler,
			@Qualifier("sessionJwtAuthentication") Converter<Jwt, AbstractAuthenticationToken> sessionAuthentication)
			throws Exception {
		var paths = PathPatternRequestMatcher.withDefaults();
		var bodyCredentialRoutes = new OrRequestMatcher(
				paths.matcher(HttpMethod.POST, "/api/v1/auth/login"),
				paths.matcher(HttpMethod.POST, "/api/v1/citizens/register"),
				paths.matcher(HttpMethod.POST, "/api/v1/citizens/login"),
				paths.matcher(HttpMethod.POST, "/api/v1/citizens/complete-registration"),
				paths.matcher(HttpMethod.POST, "/api/v1/auth/initial-password"),
				paths.matcher(HttpMethod.POST, "/api/v1/auth/refresh"),
				paths.matcher(HttpMethod.POST, "/api/v1/auth/logout"));
		var publicDiscovery = new OrRequestMatcher(
				paths.matcher(HttpMethod.GET, "/api/v1/public/villages"),
				paths.matcher(HttpMethod.GET, "/api/v1/public/villages/{villageId}/services"));
		var geographyCreationRoutes = new OrRequestMatcher(
				paths.matcher(HttpMethod.POST, "/api/v1/states"),
				paths.matcher(HttpMethod.POST, "/api/v1/states/{stateId}/districts"),
				paths.matcher(HttpMethod.POST, "/api/v1/districts/{districtId}/talukas"),
				paths.matcher(HttpMethod.POST, "/api/v1/talukas/{talukaId}/villages"));
		var apiKeyRoutes = new OrRequestMatcher(
				paths.matcher(HttpMethod.POST, "/api/v1/integrations/services/{serviceCode}/kpi-readings"),
				paths.matcher(HttpMethod.GET, "/api/v1/integrations/services/{serviceCode}/kpi-receipts/{receiptId}"));
		var bearerTokens = new DefaultBearerTokenResolver();
		http
				.csrf(AbstractHttpConfigurer::disable)
				.formLogin(AbstractHttpConfigurer::disable)
				.httpBasic(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.requestCache(AbstractHttpConfigurer::disable)
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.oauth2ResourceServer(resourceServer -> resourceServer
						.bearerTokenResolver(request -> bodyCredentialRoutes.matches(request) || apiKeyRoutes.matches(request)
								|| publicDiscovery.matches(request)
								? null : bearerTokens.resolve(request))
						.authenticationEntryPoint(authenticationEntryPoint)
						.jwt(jwt -> jwt.jwtAuthenticationConverter(sessionAuthentication)))
				.exceptionHandling(exceptions -> exceptions
						.authenticationEntryPoint(authenticationEntryPoint)
						.accessDeniedHandler(accessDeniedHandler))
				.authorizeHttpRequests(authorize -> authorize
						.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
						.requestMatchers(bodyCredentialRoutes).permitAll()
						.requestMatchers(publicDiscovery).permitAll()
						.requestMatchers(apiKeyRoutes).permitAll()
						.requestMatchers(geographyCreationRoutes).hasAuthority("geography.create")
						.anyRequest().authenticated());
		return http.build();
	}

}
