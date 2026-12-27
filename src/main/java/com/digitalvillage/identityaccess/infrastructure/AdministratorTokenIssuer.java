package com.digitalvillage.identityaccess.infrastructure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Issues the five-minute RS256 access tokens accepted by the API. */
@Component
public class AdministratorTokenIssuer {
	private final RSASSASigner signer;
	private final String issuer;
	private final String audience;
	private final String keyId;

	/**
	 * @param privateKeyFile protected PKCS#8 DER file
	 * @param publicKey Base64 X.509 DER public key
	 * @param issuer expected issuer
	 * @param audience expected audience
	 * @param keyId expected verification key ID
	 * @throws IOException if the signing key file cannot be read
	 * @throws GeneralSecurityException if a configured key is invalid
	 */
	public AdministratorTokenIssuer(
			@Value("${digital-village.jwt.private-key-file:}") String privateKeyFile,
			@Value("${digital-village.jwt.public-key:}") String publicKey,
			@Value("${digital-village.jwt.issuer:}") String issuer,
			@Value("${digital-village.jwt.audience:}") String audience,
			@Value("${digital-village.jwt.key-id:}") String keyId) throws IOException, GeneralSecurityException {
		this.issuer = issuer;
		this.audience = audience;
		this.keyId = keyId;
		if (privateKeyFile.isBlank()) {
			signer = null;
			return;
		}
		if (publicKey.isBlank() || issuer.isBlank() || audience.isBlank() || keyId.isBlank()) {
			throw new IllegalArgumentException("Token signing requires complete JWT verification settings");
		}
		KeyFactory rsa = KeyFactory.getInstance("RSA");
		byte[] privateDer = Files.readAllBytes(Path.of(privateKeyFile));
		try {
			var signingKey = (RSAPrivateCrtKey) rsa.generatePrivate(new PKCS8EncodedKeySpec(privateDer));
			var verificationKey = (RSAPublicKey) rsa.generatePublic(
					new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)));
			if (verificationKey.getModulus().bitLength() < 2048
					|| !signingKey.getModulus().equals(verificationKey.getModulus())
					|| !signingKey.getPublicExponent().equals(verificationKey.getPublicExponent())) {
				throw new IllegalArgumentException("JWT signing and verification keys do not match or the key is too short");
			}
			signer = new RSASSASigner(signingKey);
		}
		finally {
			java.util.Arrays.fill(privateDer, (byte) 0);
		}
	}

	/** @return whether access-token issuance is configured */
	public boolean available() {
		return signer != null;
	}

	/**
	 * @param account account ID
	 * @param session session ID
	 * @param version authorization version
	 * @param now issuance time
	 * @param expiry effective expiry bounded by the session deadline
	 * @return signed bearer token
	 * @throws IllegalStateException when signing fails
	 */
	public String issue(UUID account, UUID session, long version, Instant now, Instant expiry) {
		var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build(),
				new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(account.toString())
						.issueTime(Date.from(now)).expirationTime(Date.from(expiry))
						.claim("sid", session.toString()).claim("av", version).build());
		try {
			jwt.sign(signer);
			return jwt.serialize();
		}
		catch (JOSEException exception) {
			throw new IllegalStateException("Could not issue access token", exception);
		}
	}
}
