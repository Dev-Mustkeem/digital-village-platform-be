package com.digitalvillage.asset.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists Village assets and their registration audit events. */
@Repository
public class AssetRegistry {
	private static final String REGISTERED_ASSETS = """
			SELECT id, provider_id, service_id, village_id, external_asset_code, name, category, status
			FROM asset WHERE provider_id = ? AND service_id = ?
			""";
	private final JdbcTemplate jdbc;

	/** @param jdbc Asset persistence */
	public AssetRegistry(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param provider verified provider scope
	 * @param service verified service scope
	 * @param maximum maximum number of records to fetch, including lookahead
	 * @param offset number of items to skip
	 * @return registered assets ordered by external code
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Asset> list(UUID provider, UUID service, int maximum, int offset) {
		return jdbc.query(REGISTERED_ASSETS + " ORDER BY external_asset_code LIMIT ? OFFSET ?",
				(row, index) -> registeredAsset(row), provider, service, maximum, offset);
	}

	/** @param provider verified provider scope
	 * @param service verified service scope
	 * @param asset requested asset UUID
	 * @return registered asset details, or null when unavailable in this scope
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Asset find(UUID provider, UUID service, UUID asset) {
		return jdbc.query(REGISTERED_ASSETS + " AND id = ?", rows -> {
			return rows.next() ? registeredAsset(rows) : null;
		}, provider, service, asset);
	}

	/** @param row database row for a registered asset
	 * @return the asset registry projection
	 * @throws SQLException when the registry row cannot be read
	 */
	private Asset registeredAsset(ResultSet row) throws SQLException {
		return new Asset(row.getObject("id", UUID.class), row.getObject("provider_id", UUID.class),
				row.getObject("service_id", UUID.class), row.getObject("village_id", UUID.class),
				row.getString("external_asset_code"), row.getString("name"), row.getString("category"), row.getString("status"));
	}

	/** @param provider provider from the integration credential
	 * @param service service from the integration credential
	 * @param code external asset code in that namespace
	 * @return active asset identity held stable through the transaction, or null
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public ActiveAsset lockActive(UUID provider, UUID service, String code) {
		return jdbc.query("""
				SELECT id, village_id FROM asset
				WHERE provider_id = ? AND service_id = ? AND external_asset_code = ? AND status = 'ACTIVE' FOR SHARE
				""", rows -> {
			return rows.next() ? new ActiveAsset(rows.getObject("id", UUID.class), rows.getObject("village_id", UUID.class)) : null;
		}, provider, service, code);
	}

	/** @param id internal asset UUID
	 * @param villageId primary Village UUID
	 */
	public record ActiveAsset(UUID id, UUID villageId) {}

	/** @param provider authenticated provider UUID
	 * @param service verified service UUID
	 * @param asset requested asset UUID
	 * @return external asset code held stable through the request, or null when unavailable
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public String lockActiveCode(UUID provider, UUID service, UUID asset) {
		return jdbc.query("""
				SELECT external_asset_code FROM asset
				WHERE provider_id = ? AND service_id = ? AND id = ? AND status = 'ACTIVE' FOR SHARE
				""", rows -> {
			return rows.next() ? rows.getString("external_asset_code") : null;
		}, provider, service, asset);
	}

	/** @param provider owner of the assigned service
	 * @param service eligible service
	 * @param placement validated asset identity and Village placement
	 * @param assignment eligible Village service assignment
	 * @param actor authenticated provider owner
	 * @param correlationId audit reference for this request
	 * @return registered asset or null when the namespace already contains the code
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Asset register(UUID provider, UUID service, Placement placement, UUID assignment, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO asset (id, provider_id, service_id, village_id, external_asset_code, name, category, status)
				VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
				ON CONFLICT (provider_id, service_id, external_asset_code) DO NOTHING
				""", id, provider, service, placement.villageId(), placement.externalAssetCode(), placement.name(),
				placement.category());
		if (inserted == 0) {
			return null;
		}
		jdbc.update("""
				INSERT INTO asset_registration_event (id, asset_id, village_assignment_id, actor_account_id, event_type, correlation_id)
				VALUES (?, ?, ?, ?, 'ASSET_REGISTERED', ?)
				""", UUID.randomUUID(), id, assignment, actor, correlationId);
		return new Asset(id, provider, service, placement.villageId(), placement.externalAssetCode(), placement.name(),
				placement.category(), "ACTIVE");
	}

	/** @param villageId primary Village UUID
	 * @param externalAssetCode provider-defined case-sensitive identifier
	 * @param name operational display name
	 * @param category provider-defined classification code
	 */
	public record Placement(UUID villageId, String externalAssetCode, String name, String category) {}

	/** @param id registered asset UUID
	 * @param providerId owning provider UUID
	 * @param serviceId assigned service UUID
	 * @param villageId primary Village UUID
	 * @param externalAssetCode provider-defined external identifier
	 * @param name operational display name
	 * @param category provider-defined classification code
	 * @param status current registry status
	 */
	public record Asset(UUID id, UUID providerId, UUID serviceId, UUID villageId, String externalAssetCode,
			String name, String category, String status) {}
}
