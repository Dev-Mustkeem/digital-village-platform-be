package com.digitalvillage.shared.security;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Computes SHA-256 fingerprints for bounded application inputs. */
public final class Sha256 {
	private Sha256() {}

	/** @param input bytes to fingerprint
	 * @return SHA-256 digest
	 * @throws IllegalStateException if SHA-256 is absent from the runtime
	 */
	public static byte[] digest(byte[] input) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(input);
		}
		catch (NoSuchAlgorithmException unavailable) {
			throw new IllegalStateException("SHA-256 is unavailable", unavailable);
		}
	}
}
