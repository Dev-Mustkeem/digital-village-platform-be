package com.digitalvillage.geography.application;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Publishes the four active anchors for the approved Satnavari operator command. */
@Component
public class SatnavariProvisioningTargets {
	private final JdbcTemplate jdbc;

	/** @param jdbc geography SQL access */
	public SatnavariProvisioningTargets(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * @return State, District, Taluka and Village contacts in hierarchy order
	 * @throws org.springframework.dao.IncorrectResultSizeDataAccessException if the approved branch is ambiguous or missing
	 */
	public List<Target> resolve() {
		return jdbc.queryForObject("""
				SELECT s.id AS state_id, s.contact_email AS state_email, d.id AS district_id,
				       d.contact_email AS district_email, t.id AS taluka_id, t.contact_email AS taluka_email,
				       v.id AS village_id, v.contact_email AS village_email
				FROM village v JOIN taluka t ON v.taluka_id = t.id JOIN district d ON t.district_id = d.id
				JOIN state s ON d.state_id = s.id
				WHERE lower(s.name) = 'maharashtra' AND lower(d.name) = 'nagpur'
				  AND lower(t.name) = 'nagpur' AND lower(v.name) = 'satnavari'
				  AND s.active AND d.active AND t.active AND v.active
				  AND s.contact_email = 'state.admin@gmail.com' AND d.contact_email = 'district.admin@gmail.com'
				  AND t.contact_email = 'taluka.admin@gmail.com' AND v.contact_email = 'vllage.admin@gmail.com'
				""", (rows, index) -> List.of(
						new Target(rows.getObject("state_id", UUID.class), rows.getString("state_email")),
						new Target(rows.getObject("district_id", UUID.class), rows.getString("district_email")),
						new Target(rows.getObject("taluka_id", UUID.class), rows.getString("taluka_email")),
						new Target(rows.getObject("village_id", UUID.class), rows.getString("village_email"))));
	}

	/** @param id geography anchor ID
	 * @param email approved development contact email
	 */
	public record Target(UUID id, String email) {}
}
