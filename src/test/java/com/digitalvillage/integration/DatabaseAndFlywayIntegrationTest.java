package com.digitalvillage.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies PostgreSQL connectivity and Flyway migration execution.
 */
class DatabaseAndFlywayIntegrationTest extends AbstractPostgreSqlIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private Flyway flyway;

	/**
	 * Confirms the application can execute a query against PostgreSQL.
	 */
	@Test
	void connectsToPostgreSql() {
		Integer result = jdbcTemplate.queryForObject("select 1", Integer.class);
		assertEquals(1, result);
	}

	/**
	 * Confirms that the foundation migration was applied successfully.
	 */
	@Test
	void appliesFoundationMigration() {
		var applied = Arrays.stream(flyway.info().applied())
				.map(migration -> migration.getVersion().getVersion()).toList();
		assertTrue(applied.containsAll(java.util.stream.IntStream.rangeClosed(1, 24).mapToObj(Integer::toString).toList()));
	}

}
