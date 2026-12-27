package com.digitalvillage.shared.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Configures RS256 access token verification for the first protected API. */
@Configuration(proxyBeanMethods = false)
class AccessJwtConfiguration {

	private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
	private static final Duration CLOCK_SKEW = Duration.ofSeconds(10);

	/**
	 * Configures the trusted signing key and validates issuer, audience and token lifetime.
	 *
	 * @param encodedKey trusted Base64 DER public key
	 * @param keyId expected signing key identifier
	 * @param issuer expected token issuer
	 * @param audience expected token audience
	 * @return decoder that rejects all bearer tokens until verification is configured
	 * @throws GeneralSecurityException if the configured public key is invalid
	 * @throws IllegalArgumentException if the configuration is partial or the RSA key is too short
	 */
	@Bean
	JwtDecoder accessJwtDecoder(
			@Value("${digital-village.jwt.public-key:}") String encodedKey,
			@Value("${digital-village.jwt.key-id:}") String keyId,
			@Value("${digital-village.jwt.issuer:}") String issuer,
			@Value("${digital-village.jwt.audience:}") String audience) throws GeneralSecurityException {
		if (encodedKey.isBlank() && keyId.isBlank() && issuer.isBlank() && audience.isBlank()) {
			return token -> { throw new BadJwtException("Access token verification is unconfigured"); };
		}
		if (encodedKey.isBlank() || keyId.isBlank() || issuer.isBlank() || audience.isBlank()) {
			throw new IllegalArgumentException("Access token verification requires a key, key ID, issuer and audience");
		}
		var spec = new X509EncodedKeySpec(Base64.getDecoder().decode(encodedKey));
		var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
		if (key.getModulus().bitLength() < 2048) {
			throw new IllegalArgumentException("The access token verification key must be at least 2048 bits");
		}
		var decoder = NimbusJwtDecoder.withPublicKey(key).build();
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
				new JwtTimestampValidator(CLOCK_SKEW),
				new JwtIssuerValidator(issuer),
				jwt -> {
					Instant issued = jwt.getIssuedAt();
					Instant expiry = jwt.getExpiresAt();
					boolean valid = issued != null && expiry != null && expiry.isAfter(issued)
							&& !expiry.isAfter(issued.plus(MAX_LIFETIME))
							&& !issued.isAfter(Instant.now().plus(CLOCK_SKEW))
							&& jwt.getAudience() != null && jwt.getAudience().contains(audience)
							&& keyId.equals(jwt.getHeaders().get("kid"));
					return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
							new OAuth2Error("invalid_token", "Invalid access token", null));
				}));
		return decoder;
	}
}
