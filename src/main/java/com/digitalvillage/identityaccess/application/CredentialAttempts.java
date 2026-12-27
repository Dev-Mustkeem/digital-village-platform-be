package com.digitalvillage.identityaccess.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Applies the shared PostgreSQL-backed credential attempt window. */
@Repository
public class CredentialAttempts {
	private final JdbcTemplate jdbc;

	/** @param jdbc Identity persistence */
	public CredentialAttempts(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param bucket attempt counter identifier
	 * @param limit maximum admitted attempts within five minutes
	 * @return whether another attempt is allowed
	 */
	public boolean consume(String bucket, int limit) {
		return jdbc.update("""
				INSERT INTO credential_attempt_bucket (bucket_key, window_start, attempts)
				VALUES (?, statement_timestamp(), 1)
				ON CONFLICT (bucket_key) DO UPDATE SET
				    attempts = CASE WHEN credential_attempt_bucket.window_start <= statement_timestamp() - interval '5 minutes'
				        THEN 1 ELSE credential_attempt_bucket.attempts + 1 END,
				    window_start = CASE WHEN credential_attempt_bucket.window_start <= statement_timestamp() - interval '5 minutes'
				        THEN statement_timestamp() ELSE credential_attempt_bucket.window_start END
				WHERE credential_attempt_bucket.window_start <= statement_timestamp() - interval '5 minutes'
				   OR credential_attempt_bucket.attempts < ?
				""", bucket, limit) == 1;
	}
}
