package com.digitalvillage.identityaccess.application;

import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Defines login identifier and password policies. */
@Configuration(proxyBeanMethods = false)
public class CredentialRules {
	private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");

	/** @return Argon2id encoder with a 64 MiB memory cost */
	@Bean
	PasswordEncoder administratorPasswordEncoder() {
		return new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
	}

	/**
	 * @param value login email
	 * @return normalized email
	 * @throws IllegalArgumentException if the identifier is invalid
	 */
	public static String email(String value) {
		String normalized = value.strip().toLowerCase(Locale.ROOT);
		if (normalized.length() > 254 || !EMAIL.matcher(normalized).matches()) {
			throw new IllegalArgumentException("A valid login email is required");
		}
		return normalized;
	}

	/**
	 * @param password candidate password
	 * @return whether the length and simple repetition checks pass
	 */
	public static boolean acceptable(CharSequence password) {
		return password.length() >= 15 && password.length() <= 128
				&& password.chars().distinct().limit(2).count() == 2;
	}

	/** @param password candidate citizen password
	 * @return whether the length and repetition checks pass for citizen signup
	 */
	public static boolean acceptableCitizen(String password) {
		int length = password.codePointCount(0, password.length());
		return length >= 6 && length <= 128 && password.codePoints().distinct().limit(2).count() == 2;
	}
}
