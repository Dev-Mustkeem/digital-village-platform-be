package com.digitalvillage.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Exercises production JWT verification and PostgreSQL-backed geography scope checks. */
@Transactional
@AutoConfigureMockMvc
class VillageReadIntegrationTest extends AbstractPostgreSqlIntegrationTest {

	private static final KeyPair KEYS = generateKeys();
	private static final String ISSUER = "https://identity.example.test";
	private static final String AUDIENCE = "digital-village-test";
	private static final String KEY_ID = "integration";
	private static final String ROUTE = "/api/v1/villages/{id}";

	@Autowired private JdbcTemplate jdbc;
	@Autowired private MockMvc mvc;
	@Autowired private ObjectMapper json;
	@Autowired private PasswordEncoder passwords;
	private UUID account;
	private UUID session;

	/** @param properties test-only JWT key and claim configuration */
	@DynamicPropertySource
	static void configureJwt(DynamicPropertyRegistry properties) {
		properties.add("digital-village.jwt.public-key",
				() -> Base64.getEncoder().encodeToString(KEYS.getPublic().getEncoded()));
		properties.add("digital-village.jwt.key-id", () -> KEY_ID);
		properties.add("digital-village.jwt.private-key-file", () -> "");
		properties.add("digital-village.jwt.issuer", () -> ISSUER);
		properties.add("digital-village.jwt.audience", () -> AUDIENCE);
	}

	/** Creates an active session with no default authorization grants. */
	@BeforeEach
	void createSession() {
		account = UUID.randomUUID();
		session = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO account (id, login_identifier, password_hash, status, password_change_required)
				VALUES (?, ?, 'test-fixture-unused', 'ACTIVE', FALSE)
				""", account, account.toString());
		jdbc.update("INSERT INTO auth_session (id, account_id, expires_at) VALUES (?, ?, now() + interval '1 hour')",
				session, account);
	}

	/** @throws Exception when a JWT or HTTP request cannot be produced */
	@Test
	void globalAdminProvisionsOneStateAdminAndAuditsTheStateGrant() throws Exception {
		Path home = insertPath(true, true);
		Path inactive = insertPath(false, true);
		grant("GLOBAL", home);
		String email = UUID.randomUUID() + "@example.test";
		String route = "/api/v1/states/" + home.state() + "/admins";
		for (String role : new String[]{"super_admin", "district_admin", "village_admin"}) {
			provisionOn(route, email, role).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		for (UUID state : new UUID[]{inactive.state(), UUID.randomUUID()}) {
			provisionOn("/api/v1/states/" + state + "/admins", email, "state_admin")
					.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STATE_NOT_FOUND"));
		}
		assertNoDelegation(email);
		assertDelegation(route, email, "state_admin", "STATE", "stateId", home.state());
		provisionOn(route, email, "state_admin").andExpect(status().isConflict())
				.andExpect(jsonPath("$.temporaryPassword").doesNotExist());
		assertEquals(1, delegatedAuditCount());
	}

	/** @throws Exception when a JWT or HTTP request cannot be produced */
	@Test
	void rejectsStateProvisioningFromEveryScopedAdminEvenInTheirOwnState() throws Exception {
		Path home = insertPath(true, true);
		String email = UUID.randomUUID() + "@example.test";
		String route = "/api/v1/states/" + home.state() + "/admins";
		for (String scope : new String[]{"STATE", "DISTRICT", "TALUKA", "VILLAGE"}) {
			jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
			grant(scope, home);
			provisionOn(route, email, "state_admin").andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		assertNoDelegation(email);
	}

	/** @throws Exception when a JWT or the HTTP request cannot be produced */
	@Test
	void stateAdminProvisionsOneDistrictAdminAndAuditsTheExactScope() throws Exception {
		Path home = insertPath(true, true);
		grant("STATE", home);
		String email = UUID.randomUUID() + "@example.test";
		var response = provision(home.district(), email.toUpperCase(java.util.Locale.ROOT), "district_admin")
				.andExpect(status().isCreated())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.role").value("district_admin"))
				.andExpect(jsonPath("$.districtId").value(home.district().toString()))
				.andExpect(jsonPath("$.passwordChangeRequired").value(true))
				.andReturn().getResponse();
		var responseJson = json.readTree(response.getContentAsString());
		UUID subject = UUID.fromString(responseJson.get("accountId").asText());
		String hash = jdbc.queryForObject("SELECT password_hash FROM account WHERE id = ?", String.class, subject);
		assertTrue(passwords.matches(responseJson.get("temporaryPassword").asText(), hash));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM access_grant WHERE account_id = ?
				  AND role_code = 'district_admin' AND scope_kind = 'DISTRICT' AND district_id = ?
				""", Integer.class, subject, home.district()));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event
				WHERE event_type = 'DISTRICT_ADMIN_DELEGATED' AND subject_id = ? AND actor_reference = ?
				  AND scope_kind = 'DISTRICT' AND scope_anchor_id = ? AND correlation_id = 'district-delegation-test'
				""", Integer.class, subject, "account:" + account, home.district()));
		provision(home.district(), email, "district_admin").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ADMIN_ACCOUNT_CONFLICT"))
				.andExpect(jsonPath("$.temporaryPassword").doesNotExist());
		assertEquals(1, delegatedAuditCount());
	}

	/** @throws Exception when a JWT or the HTTP request cannot be produced */
	@Test
	void rejectsPeerHigherAndOutsideStateDelegationsWithoutCreatingAnAccount() throws Exception {
		Path home = insertPath(true, true);
		Path peerState = insertPath(true, true);
		grant("STATE", home);
		String email = UUID.randomUUID() + "@example.test";
		for (String role : new String[]{"state_admin", "super_admin"}) {
			provision(home.district(), email, role).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		for (UUID district : new UUID[]{peerState.district(), UUID.randomUUID()}) {
			provision(district, email, "district_admin").andExpect(status().isNotFound())
					.andExpect(jsonPath("$.code").value("DISTRICT_NOT_FOUND"))
					.andExpect(jsonPath("$.message").value("District not found"));
		}
		jdbc.update("UPDATE district SET active = false WHERE id = ?", home.district());
		provision(home.district(), email, "district_admin").andExpect(status().isNotFound());
		jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
		grant("DISTRICT", home);
		provision(home.district(), email, "district_admin").andExpect(status().isForbidden());
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account WHERE login_identifier = ?", Integer.class, email));
		assertEquals(0, delegatedAuditCount());
	}

	/** @throws Exception when a JWT or HTTP request cannot be produced */
	@Test
	void districtAdminCanProvisionTalukaAdminOnlyWithinTheGrantedDistrict() throws Exception {
		Path home = insertPath(true, true);
		grant("DISTRICT", home);
		UUID siblingDistrict = UUID.randomUUID();
		UUID otherTaluka = UUID.randomUUID();
		jdbc.update("INSERT INTO district VALUES (?, ?, 'D2', 'Sibling District', true)",
				siblingDistrict, home.state());
		jdbc.update("INSERT INTO taluka VALUES (?, ?, 'T2', 'Other Taluka', true)", otherTaluka, siblingDistrict);
		String email = UUID.randomUUID() + "@example.test";
		String route = "/api/v1/talukas/" + home.taluka() + "/admins";
		for (String role : new String[]{"district_admin", "state_admin", "super_admin", "village_admin"}) {
			provisionOn(route, email, role).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		provisionOn("/api/v1/talukas/" + otherTaluka + "/admins", email, "taluka_admin")
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TALUKA_NOT_FOUND"));
		provisionOn("/api/v1/villages/" + home.village() + "/admins", email, "village_admin")
				.andExpect(status().isForbidden());
		assertNoDelegation(email);
		assertDelegation(route, email, "taluka_admin", "TALUKA", "talukaId", home.taluka());
	}

	/** @throws Exception when a JWT or HTTP request cannot be produced */
	@Test
	void talukaAdminCanProvisionVillageAdminOnlyWithinTheGrantedTaluka() throws Exception {
		Path home = insertPath(true, true);
		grant("TALUKA", home);
		UUID peerTaluka = UUID.randomUUID();
		UUID outsideVillage = UUID.randomUUID();
		jdbc.update("INSERT INTO taluka VALUES (?, ?, 'T2', 'Sibling Taluka', true)", peerTaluka, home.district());
		jdbc.update("INSERT INTO village VALUES (?, ?, 'V2', 'Outside Village', true)", outsideVillage, peerTaluka);
		String email = UUID.randomUUID() + "@example.test";
		String route = "/api/v1/villages/" + home.village() + "/admins";
		for (String role : new String[]{"taluka_admin", "district_admin", "state_admin", "super_admin"}) {
			provisionOn(route, email, role).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		provisionOn("/api/v1/villages/" + outsideVillage + "/admins", email, "village_admin")
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VILLAGE_NOT_FOUND"));
		jdbc.update("UPDATE district SET active = false WHERE id = ?", home.district());
		provisionOn(route, email, "village_admin").andExpect(status().isNotFound());
		jdbc.update("UPDATE district SET active = true WHERE id = ?", home.district());
		assertNoDelegation(email);
		assertDelegation(route, email, "village_admin", "VILLAGE", "villageId", home.village());
	}

	/** @param email attempted login
	 * Verifies rejected operations left neither an account nor a delegation audit record.
	 */
	private void assertNoDelegation(String email) {
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account WHERE login_identifier = ?", Integer.class, email));
		assertEquals(0, delegatedAuditCount());
	}

	/** @param route targeted delegation endpoint
	 * @param email candidate login
	 * @param role expected role
	 * @param kind expected stored scope level
	 * @param field expected response anchor field
	 * @param target expected anchor
	 * @throws Exception when a JWT or HTTP request cannot be produced
	 */
	private void assertDelegation(String route, String email, String role, String kind, String field, UUID target) throws Exception {
		var response = provisionOn(route, email, role).andExpect(status().isCreated())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.role").value(role))
				.andExpect(jsonPath("$." + field).value(target.toString()))
				.andExpect(jsonPath("$.passwordChangeRequired").value(true)).andReturn().getResponse();
		var created = json.readTree(response.getContentAsString());
		UUID subject = UUID.fromString(created.get("accountId").asText());
		assertTrue(passwords.matches(created.get("temporaryPassword").asText(),
				jdbc.queryForObject("SELECT password_hash FROM account WHERE id = ?", String.class, subject)));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM access_grant WHERE account_id = ? AND role_code = ? AND scope_kind = ?
				AND COALESCE(state_id, taluka_id, village_id) = ?
				""", Integer.class, subject, role, kind, target));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event
				WHERE actor_reference = ? AND subject_id = ? AND scope_kind = ? AND scope_anchor_id = ?
				  AND event_type = ?
				""", Integer.class, "account:" + account, subject, kind, target, kind + "_ADMIN_DELEGATED"));
		assertEquals(1, delegatedAuditCount());
	}

	/** @param district target District
	 * @param email candidate login
	 * @param role requested role
	 * @return HTTP assertions
	 * @throws Exception when a JWT or the HTTP request cannot be produced
	 */
	private ResultActions provision(UUID district, String email, String role) throws Exception {
		return provisionOn("/api/v1/districts/" + district + "/admins", email, role);
	}

	/** @param route delegation route
	 * @param email candidate login
	 * @param role requested role
	 * @return HTTP assertions
	 * @throws Exception when a JWT or the HTTP request cannot be produced
	 */
	private ResultActions provisionOn(String route, String email, String role) throws Exception {
		Instant now = Instant.now();
		return mvc.perform(post(route)
				.contentType(MediaType.APPLICATION_JSON)
				.header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0))
				.header("X-Correlation-ID", "district-delegation-test")
				.content(json.writeValueAsString(Map.of("email", email, "role", role))));
	}

	/** @return delegation audit count for the test actor */
	private int delegatedAuditCount() {
		return jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event
				WHERE actor_reference = ? AND event_type IN
				    ('STATE_ADMIN_DELEGATED', 'DISTRICT_ADMIN_DELEGATED', 'TALUKA_ADMIN_DELEGATED', 'VILLAGE_ADMIN_DELEGATED')
				""", Integer.class, "account:" + account);
	}

	/** @throws Exception when the request or token signing fails */
	@Test
	void globalAdminCreatesTheFullHierarchyAndWritesAuditEvents() throws Exception {
		grant("GLOBAL", insertPath(true, true));
		String stateCode = "t-" + UUID.randomUUID().toString().substring(0, 12);
		UUID state = createdNode(create("/api/v1/states", stateCode, " State "));
		UUID district = createdNode(create("/api/v1/states/" + state + "/districts", "d", "District"));
		UUID taluka = createdNode(create("/api/v1/districts/" + district + "/talukas", "t", "Taluka"));
		UUID village = createdNode(create("/api/v1/talukas/" + taluka + "/villages", "v", "Village"));
		assertEquals(stateCode.toUpperCase(java.util.Locale.ROOT),
				jdbc.queryForObject("SELECT code FROM state WHERE id = ?", String.class, state));
		assertEquals(state, jdbc.queryForObject("SELECT state_id FROM district WHERE id = ?", UUID.class, district));
		assertEquals(district, jdbc.queryForObject("SELECT district_id FROM taluka WHERE id = ?", UUID.class, taluka));
		assertEquals(taluka, jdbc.queryForObject("SELECT taluka_id FROM village WHERE id = ?", UUID.class, village));
		assertEquals(4, auditCount());
		assertEquals("VILLAGE", jdbc.queryForObject("""
				SELECT target_level FROM geography_creation_audit
				WHERE target_id = ? AND parent_id = ? AND actor_account_id = ?
				  AND action = 'GEOGRAPHY_CREATED' AND outcome = 'SUCCESS' AND correlation_id = 'geo-create-test'
				""", String.class, village, taluka, account));
		read(village).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("V"));
	}

	/** @throws Exception when the request or token signing fails */
	@Test
	void rejectsDuplicatesAndInactiveOrMissingParentsWithoutAddingSuccessEvents() throws Exception {
		Path home = insertPath(true, true);
		Path peer = insertPath(true, true);
		Path inactive = insertPath(false, true);
		grant("GLOBAL", home);
		jdbc.update("UPDATE village SET code = 'legacy' WHERE id = ?", home.village());
		create("/api/v1/talukas/" + home.taluka() + "/villages", " LEGACY ", "Duplicate")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GEOGRAPHY_CODE_CONFLICT"));
		create("/api/v1/talukas/" + peer.taluka() + "/villages", "LEGACY", "Valid in another branch")
				.andExpect(status().isCreated());
		create("/api/v1/talukas/" + inactive.taluka() + "/villages", "NEW", "Inactive ancestry")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GEOGRAPHY_PARENT_INACTIVE"));
		create("/api/v1/states/" + inactive.state() + "/districts", "NEW", "Inactive parent")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GEOGRAPHY_PARENT_INACTIVE"));
		create("/api/v1/districts/" + UUID.randomUUID() + "/talukas", "NEW", "Missing parent")
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GEOGRAPHY_PARENT_NOT_FOUND"));
		create("/api/v1/talukas/bad-id/villages", "NEW", "Malformed parent")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PATH_PARAMETER"));
		create("/api/v1/states", "bad code", "Bad")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_GEOGRAPHY_INPUT"));
		assertEquals(1, auditCount());
	}

	/** @throws Exception when the request or token signing fails */
	@Test
	void scopedAdministratorsCannotCreateEvenInsideTheirOwnBranch() throws Exception {
		Path home = insertPath(true, true);
		for (String scope : new String[]{"STATE", "DISTRICT", "TALUKA", "VILLAGE"}) {
			jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
			grant(scope, home);
			for (String route : new String[]{"/api/v1/states", "/api/v1/states/" + home.state() + "/districts",
					"/api/v1/districts/" + home.district() + "/talukas",
					"/api/v1/talukas/" + home.taluka() + "/villages"}) {
				create(route, "NEW", "Denied")
						.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
			}
		}
		mvc.perform(post("/api/v1/states").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isUnauthorized());
		assertEquals(0, auditCount());
	}

	/** @throws Exception when the request or token signing fails */
	@Test
	void reportsUnsupportedGeographyMethodsAs405() throws Exception {
		grant("GLOBAL", insertPath(true, true));
		Instant now = Instant.now();
		mvc.perform(put("/api/v1/states").contentType(MediaType.APPLICATION_JSON).content("{}")
				.header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0)))
				.andExpect(status().isMethodNotAllowed())
				.andExpect(header().string("Allow", containsString("POST")))
				.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
	}

	/** @param route create route
	 * @param code proposed code
	 * @param name proposed name
	 * @return response assertions
	 * @throws Exception when the request or token signing fails
	 */
	private ResultActions create(String route, String code, String name) throws Exception {
		Instant now = Instant.now();
		return mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON)
				.header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0))
				.header("X-Correlation-ID", "geo-create-test")
				.content(json.writeValueAsString(Map.of("code", code, "name", name))));
	}

	/** @param actions completed request
	 * @return created node ID
	 * @throws Exception when an assertion or response decoding fails
	 */
	private UUID createdNode(ResultActions actions) throws Exception {
		var response = actions.andExpect(status().isCreated()).andExpect(jsonPath("$.id").isString())
				.andReturn().getResponse();
		return UUID.fromString(json.readTree(response.getContentAsString()).get("id").asText());
	}

	/** @return number of success events attributed to this test account */
	private int auditCount() {
		return jdbc.queryForObject("SELECT count(*) FROM geography_creation_audit WHERE actor_account_id = ?",
				Integer.class, account);
	}

	/** @throws Exception if a JWT cannot be signed or a request cannot run */
	@Test
	void acceptsEachHierarchyLevelAndGlobalAccess() throws Exception {
		Path path = insertPath(true, true);
		for (String scope : new String[]{"STATE", "DISTRICT", "TALUKA", "VILLAGE", "GLOBAL"}) {
			jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
			grant(scope, path);
			read(path.village())
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.id").value(path.village().toString()))
					.andExpect(jsonPath("$.name").value("Village"))
					.andExpect(jsonPath("$.code").isString())
					.andExpect(jsonPath("$.length()").value(3))
					.andExpect(header().string("Cache-Control", "no-store"))
					.andExpect(header().exists("X-Correlation-ID"));
		}
	}

	/** @throws Exception if a JWT cannot be signed or a request cannot run */
	@Test
	void concealsPeerBranchesMissingInactiveAndUnauthorizedVillages() throws Exception {
		Path home = insertPath(true, true);
		Path peer = insertPath(true, true);
		for (String scope : new String[]{"STATE", "DISTRICT", "TALUKA", "VILLAGE"}) {
			jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
			grant(scope, home);
			concealed(peer.village());
		}
		concealed(UUID.randomUUID());
		jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
		concealed(home.village());
		grant("GLOBAL", home);
		concealed(insertPath(true, false).village());
		concealed(insertPath(false, true).village());
	}

	/** @throws Exception if a JWT cannot be signed or a request cannot run */
	@Test
	void isolatesSiblingBranchesAndDoesNotCombinePermissionsAcrossGrants() throws Exception {
		Path home = insertPath(true, true);
		UUID siblingVillage = UUID.randomUUID();
		UUID siblingTaluka = UUID.randomUUID();
		UUID siblingDistrict = UUID.randomUUID();
		jdbc.update("INSERT INTO village VALUES (?, ?, 'V2', 'Sibling Village', TRUE)", siblingVillage, home.taluka());
		jdbc.update("INSERT INTO taluka VALUES (?, ?, 'T2', 'Sibling Taluka', TRUE)", siblingTaluka, home.district());
		jdbc.update("INSERT INTO district VALUES (?, ?, 'D2', 'Sibling District', TRUE)", siblingDistrict, home.state());
		UUID villageInSiblingTaluka = UUID.randomUUID();
		UUID talukaInSiblingDistrict = UUID.randomUUID();
		UUID villageInSiblingDistrict = UUID.randomUUID();
		jdbc.update("INSERT INTO village VALUES (?, ?, 'V', 'Village', TRUE)", villageInSiblingTaluka, siblingTaluka);
		jdbc.update("INSERT INTO taluka VALUES (?, ?, 'T', 'Taluka', TRUE)", talukaInSiblingDistrict, siblingDistrict);
		jdbc.update("INSERT INTO village VALUES (?, ?, 'V', 'Village', TRUE)", villageInSiblingDistrict, talukaInSiblingDistrict);

		grant("VILLAGE", home);
		concealed(siblingVillage);
		grant("TALUKA", home);
		concealed(villageInSiblingTaluka);
		grant("DISTRICT", home);
		concealed(villageInSiblingDistrict);

		jdbc.update("DELETE FROM access_grant WHERE account_id = ? AND scope_kind <> 'VILLAGE'", account);
		jdbc.update("DELETE FROM role_permission WHERE role_code = 'village_admin' AND permission_code = 'geography.read'");
		grant("DISTRICT", new Path(home.state(), siblingDistrict, talukaInSiblingDistrict, villageInSiblingDistrict));
		read(villageInSiblingDistrict).andExpect(status().isOk());
		concealed(home.village());
	}

	/** @throws Exception if a JWT cannot be signed or a request cannot run */
	@Test
	void listsOnlyActiveInScopeNodesAndPaginatesAfterFiltering() throws Exception {
		Path home = insertPath(true, true);
		Path otherState = insertPath(true, true);
		UUID peerDistrict = UUID.randomUUID();
		UUID peerTaluka = UUID.randomUUID();
		UUID peerVillage = UUID.randomUUID();
		UUID inactiveTaluka = UUID.randomUUID();
		UUID secondHomeVillage = UUID.randomUUID();
		jdbc.update("INSERT INTO district (id, state_id, code, name, active) VALUES (?, ?, 'D2', 'Peer', true)",
				peerDistrict, home.state());
		jdbc.update("INSERT INTO taluka (id, district_id, code, name, active) VALUES (?, ?, 'P', 'Peer', true)",
				peerTaluka, peerDistrict);
		jdbc.update("INSERT INTO taluka (id, district_id, code, name, active) VALUES (?, ?, 'I', 'Inactive', false)",
				inactiveTaluka, home.district());
		jdbc.update("INSERT INTO village (id, taluka_id, code, name, active) VALUES (?, ?, 'A', 'Peer Village', true)",
				peerVillage, peerTaluka);
		jdbc.update("INSERT INTO village (id, taluka_id, code, name, active) VALUES (?, ?, 'B', 'Hidden Village', true)",
				UUID.randomUUID(), inactiveTaluka);
		jdbc.update("INSERT INTO village (id, taluka_id, code, name, active) VALUES (?, ?, 'Z', 'Second Village', true)",
				secondHomeVillage, home.taluka());

		grant("STATE", home);
		list("states", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].id").value(home.state().toString()));
		list("districts", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
		concealed(otherState.village());
		jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);

		grant("DISTRICT", home);
		list("states", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		list("districts", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].id").value(home.district().toString()));
		list("talukas", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].id").value(home.taluka().toString()));
		list("villages", 1, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(home.village().toString()))
				.andExpect(jsonPath("$.hasNext").value(true));
		list("villages", 1, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(secondHomeVillage.toString()))
				.andExpect(jsonPath("$.hasNext").value(false));
		list("villages", 1, 2).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		list("villages", 101, 0).andExpect(status().isBadRequest());
		mvc.perform(get("/api/v1/states")).andExpect(status().isUnauthorized());

		jdbc.update("DELETE FROM access_grant WHERE account_id = ?", account);
		grant("VILLAGE", home);
		list("villages", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].id").value(home.village().toString()));
		list("talukas", 20, 0).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
	}

	/** @param collection requested geography list
	 * @param limit requested page size
	 * @param offset page start
	 * @return request assertions
	 * @throws Exception if signing or the request fails
	 */
	private ResultActions list(String collection, int limit, int offset) throws Exception {
		Instant now = Instant.now();
		return mvc.perform(get("/api/v1/{collection}", collection)
				.param("limit", Integer.toString(limit)).param("offset", Integer.toString(offset))
				.header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0)));
	}

	/** @throws Exception if a JWT cannot be signed or a request cannot run */
	@Test
	void authenticatesBeforeVillageLookupAndEnforcesCurrentSession() throws Exception {
		UUID unknown = UUID.randomUUID();
		mvc.perform(get(ROUTE, unknown)).andExpect(status().isUnauthorized())
				.andExpect(header().string("WWW-Authenticate", "Bearer"));
		mvc.perform(get(ROUTE, unknown).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
		Instant now = Instant.now();
		mvc.perform(get(ROUTE, unknown).header("Authorization", "Bearer " + token(now.minusSeconds(320), now.minusSeconds(20), 0)))
				.andExpect(status().isUnauthorized());
		mvc.perform(get(ROUTE, unknown).header("Authorization", "Bearer " + token(now, now.plusSeconds(301), 0)))
				.andExpect(status().isUnauthorized());
		mvc.perform(get(ROUTE, "bad-id").header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PATH_PARAMETER"));
		jdbc.update("UPDATE account SET authorization_version = 1 WHERE id = ?", account);
		read(unknown).andExpect(status().isUnauthorized());
		jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE id = ?", session);
		mvc.perform(get(ROUTE, unknown).header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 1)))
				.andExpect(status().isUnauthorized());
	}

	/**
	 * @param id requested village
	 * @throws Exception if a JWT cannot be signed or a request cannot run
	 */
	private void concealed(UUID id) throws Exception {
		read(id).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("VILLAGE_NOT_FOUND"))
				.andExpect(jsonPath("$.message").value("Village not found"))
				.andExpect(jsonPath("$.fieldErrors").isEmpty())
				.andExpect(header().string("Cache-Control", "no-store"));
	}

	/**
	 * @param id requested village
	 * @return response assertions
	 * @throws Exception if a JWT cannot be signed or a request cannot run
	 */
	private ResultActions read(UUID id) throws Exception {
		Instant now = Instant.now();
		return mvc.perform(get(ROUTE, id).header("Authorization", "Bearer " + token(now, now.plusSeconds(300), 0)));
	}

	/**
	 * @param issued token issuance time
	 * @param expiry token expiry time
	 * @param version claimed authorization version
	 * @return signed test token
	 * @throws JOSEException if signing fails
	 */
	private String token(Instant issued, Instant expiry, long version) throws JOSEException {
		SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(),
				new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject(account.toString())
						.issueTime(Date.from(issued)).expirationTime(Date.from(expiry))
						.claim("sid", session.toString()).claim("av", version).build());
		token.sign(new RSASSASigner(KEYS.getPrivate()));
		return token.serialize();
	}

	/**
	 * @param activeState whether the ancestor is active
	 * @param activeVillage whether the village is active
	 * @return identifiers of the inserted branch
	 */
	private Path insertPath(boolean activeState, boolean activeVillage) {
		Path path = new Path(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
		jdbc.update("INSERT INTO state VALUES (?, ?, 'State', ?)", path.state(), path.state().toString(), activeState);
		jdbc.update("INSERT INTO district VALUES (?, ?, 'D', 'District', TRUE)", path.district(), path.state());
		jdbc.update("INSERT INTO taluka VALUES (?, ?, 'T', 'Taluka', TRUE)", path.taluka(), path.district());
		jdbc.update("INSERT INTO village VALUES (?, ?, 'V', 'Village', ?)", path.village(), path.taluka(), activeVillage);
		return path;
	}

	/**
	 * @param scope scope kind
	 * @param path branch containing the grant anchor
	 */
	private void grant(String scope, Path path) {
		String role = "GLOBAL".equals(scope) ? "super_admin" : scope.toLowerCase(java.util.Locale.ROOT) + "_admin";
		jdbc.update("INSERT INTO access_grant VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), account,
				role, scope, scope.equals("STATE") ? path.state() : null,
				scope.equals("DISTRICT") ? path.district() : null, scope.equals("TALUKA") ? path.taluka() : null,
				scope.equals("VILLAGE") ? path.village() : null);
	}

	/**
	 * @return in-memory RSA signing keys for this test run
	 * @throws IllegalStateException if RSA key generation is unavailable
	 */
	private static KeyPair generateKeys() {
		try {
			var generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (GeneralSecurityException failure) {
			throw new IllegalStateException("Cannot generate test signing key", failure);
		}
	}

	/**
	 * @param state state ID
	 * @param district district ID
	 * @param taluka taluka ID
	 * @param village village ID
	 */
	private record Path(UUID state, UUID district, UUID taluka, UUID village) {}
}
