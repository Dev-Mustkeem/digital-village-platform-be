package com.digitalvillage.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPairGenerator;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.AdministratorProvisioning;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Verifies first-admin activation and real token issuance with PostgreSQL. */
@Transactional
@AutoConfigureMockMvc
class AdministratorAuthenticationIntegrationTest extends AbstractPostgreSqlIntegrationTest {
	private static final SigningFixture SIGNING = createSigningFixture();
	private static final String INITIAL = "test-only-initial-9mX6";
	private static final String REPLACEMENT = "test-only-replacement-7Rzq";

	@Autowired private AdministratorProvisioning provisioning;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private MockMvc mvc;
	@Autowired private ObjectMapper json;
	@Autowired private PasswordEncoder passwords;

	/** @param registry configuration for temporary signing keys */
	@DynamicPropertySource
	static void configureJwt(DynamicPropertyRegistry registry) {
		registry.add("digital-village.jwt.public-key", SIGNING::publicKey);
		registry.add("digital-village.jwt.private-key-file", () -> SIGNING.privateFile().toString());
		registry.add("digital-village.jwt.key-id", () -> "login-test");
		registry.add("digital-village.jwt.issuer", () -> "https://login.example.test");
		registry.add("digital-village.jwt.audience", () -> "digital-village-test");
	}

	/** @throws Exception if requests or response decoding fail */
	@Test
	void bootstrapOnceAndRequirePasswordChangeBeforeIssuingUsableToken() throws Exception {
		jdbc.execute("CREATE TEMP TABLE admin_bootstrap (LIKE admin_bootstrap INCLUDING ALL) ON COMMIT DROP");
		jdbc.execute("CREATE TEMP TABLE access_grant (LIKE access_grant INCLUDING ALL) ON COMMIT DROP");
		jdbc.update("INSERT INTO admin_bootstrap (singleton) VALUES (true)");
		String email = UUID.randomUUID() + "@example.test";
		UUID account = provisioning.bootstrap(email, INITIAL, "integration-test");
		assertEquals("GLOBAL", jdbc.queryForObject("SELECT scope_kind FROM access_grant WHERE account_id = ?", String.class, account));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event WHERE subject_id = ? AND event_type = 'FIRST_ADMIN_BOOTSTRAPPED'
				""", Integer.class, account));

		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Credentials(email.toUpperCase(java.util.Locale.ROOT), INITIAL))))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
		mvc.perform(post("/api/v1/auth/initial-password").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Change(email, INITIAL, "000000"))))
				.andExpect(status().isBadRequest());
		mvc.perform(post("/api/v1/auth/initial-password").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Change(email, INITIAL, REPLACEMENT))))
				.andExpect(status().isNoContent());
		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Credentials(email, INITIAL))))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
		var response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Credentials(email, REPLACEMENT))))
				.andExpect(status().isOk()).andExpect(jsonPath("$.expiresIn").value(300))
				.andExpect(jsonPath("$.tokenType").value("Bearer")).andReturn().getResponse();
		String token = json.readTree(response.getContentAsString()).path("accessToken").asText();
		mvc.perform(get("/api/v1/villages/{id}", UUID.randomUUID()).header("Authorization", "Bearer " + token))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VILLAGE_NOT_FOUND"));
		assertThrows(IllegalStateException.class, () -> provisioning.bootstrap(email, INITIAL, "integration-test"));
	}

	/** @throws Exception if authentication requests cannot run */
	@Test
	void limitsCredentialAttempts() throws Exception {
		String source = "192.0.2.50";
		jdbc.update("INSERT INTO credential_attempt_bucket (bucket_key, window_start, attempts) VALUES (?, now(), 50)",
				"source:" + source);
		mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.with(request -> { request.setRemoteAddr(source); return request; })
				.content(json.writeValueAsString(new Credentials("unknown@example.test", INITIAL))))
				.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
	}

	/** @throws Exception when requests or JSON decoding fail */
	@Test
	void providerActivationGrantsOnlyTheNewOwnerAccessToTheirOwnProvider() throws Exception {
		String administrator = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), administrator);
		String adminBearer = signIn(administrator).access();
		String ownerA = UUID.randomUUID() + "@example.test";
		String ownerB = UUID.randomUUID() + "@example.test";
		String registration = UUID.randomUUID().toString();
		String providerA = onboardProvider(adminBearer, "IN-DEMO", registration, ownerA);
		String providerB = onboardProvider(adminBearer, "IN-OTHER", registration, ownerB);
		mvc.perform(providerOnboarding(adminBearer, " in-demo ", registration.toUpperCase(java.util.Locale.ROOT), ownerA))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROVIDER_REGISTRATION_CONFLICT"));
		assertEquals(0, jdbc.queryForObject("""
				SELECT count(*) FROM account WHERE login_identifier IN (?, ?)
				""", Integer.class, ownerA, ownerB));

		var activationA = activateProvider(adminBearer, providerA);
		var activationB = activateProvider(adminBearer, providerB);
		String bearerA = activateOwnerAndSignIn(ownerA, activationA.path("temporaryPassword").asText());
		String bearerB = activateOwnerAndSignIn(ownerB, activationB.path("temporaryPassword").asText());
		providerRead(bearerA, providerA).andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(providerA)).andExpect(jsonPath("$.status").value("ACTIVE"));
		providerRead(bearerB, providerB).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(providerB));
		for (String denied : new String[]{providerB, UUID.randomUUID().toString()}) {
			providerRead(bearerA, denied).andExpect(status().isNotFound())
					.andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"))
					.andExpect(jsonPath("$.message").value("Provider not found"));
		}
		providerRead(bearerB, providerA).andExpect(status().isNotFound());
		mvc.perform(providerOnboarding(bearerA, "IN-DEMO", UUID.randomUUID().toString(), ownerA))
				.andExpect(status().isForbidden());
		mvc.perform(post("/api/v1/providers/{id}/activate", providerB).header("Authorization", "Bearer " + bearerA))
				.andExpect(status().isForbidden());
		mvc.perform(post("/api/v1/providers/{id}/activate", providerA).header("Authorization", "Bearer " + adminBearer))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.temporaryPassword").doesNotExist());
		assertEquals(2, jdbc.queryForObject("""
				SELECT count(*) FROM provider_audit_event
				WHERE provider_id = ? AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, UUID.fromString(providerA), administrator));
	}

	/** @throws Exception when requests or JSON decoding fail */
	@Test
	void providerActivationWithExistingOwnerEmailLeavesProviderPendingWithoutAGrant() throws Exception {
		String administrator = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), administrator);
		String adminBearer = signIn(administrator).access();
		String priorAccount = activatedAccount();
		String provider = onboardProvider(adminBearer, "IN-DEMO", UUID.randomUUID().toString(), priorAccount);
		mvc.perform(post("/api/v1/providers/{id}/activate", provider).header("Authorization", "Bearer " + adminBearer))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PROVIDER_OWNER_ACCOUNT_CONFLICT"));
		providerRead(adminBearer, provider).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("PENDING_VERIFICATION"));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM provider_access_grant WHERE provider_id = ?",
				Integer.class, UUID.fromString(provider)));
		assertEquals(0, jdbc.queryForObject("""
				SELECT count(*) FROM provider_audit_event WHERE provider_id = ? AND event_type = 'PROVIDER_ACTIVATED'
				""", Integer.class, UUID.fromString(provider)));
	}

	/** @throws Exception if signing, request processing, or JSON decoding fails */
	@Test
	void serviceCatalogEnforcesProviderScopeAndOnlyApprovesSubmittedRevisions() throws Exception {
		String admin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), admin);
		String adminBearer = signIn(admin).access();
		String ownerA = UUID.randomUUID() + "@example.test";
		String ownerB = UUID.randomUUID() + "@example.test";
		String providerA = onboardProvider(adminBearer, "IN-DEMO", UUID.randomUUID().toString(), ownerA);
		String providerB = onboardProvider(adminBearer, "IN-DEMO", UUID.randomUUID().toString(), ownerB);
		String pending = onboardProvider(adminBearer, "IN-DEMO", UUID.randomUUID().toString(), UUID.randomUUID() + "@example.test");
		String bearerA = activateOwnerAndSignIn(ownerA, activateProvider(adminBearer, providerA).path("temporaryPassword").asText());
		String bearerB = activateOwnerAndSignIn(ownerB, activateProvider(adminBearer, providerB).path("temporaryPassword").asText());

		mvc.perform(serviceDraft(bearerA, providerB, "RURAL-SUPPORT")).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		mvc.perform(serviceDraft(bearerA, pending, "RURAL-SUPPORT")).andExpect(status().isNotFound());
		var response = mvc.perform(serviceDraft(bearerA, providerA, " rural-support "))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("RURAL-SUPPORT"))
				.andExpect(jsonPath("$.revisionNumber").value(1)).andExpect(jsonPath("$.status").value("DRAFT"))
				.andReturn().getResponse();
		var draft = json.readTree(response.getContentAsString());
		String service = draft.path("id").asText();
		assertEquals(providerA, draft.path("providerId").asText());
		mvc.perform(serviceDraft(bearerA, providerA, "RURAL-SUPPORT")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SERVICE_CODE_CONFLICT"));
		mvc.perform(serviceDraft(bearerB, providerB, "RURAL-SUPPORT")).andExpect(status().isCreated());

		serviceAction(bearerB, providerA, service, "submit").andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		serviceAction(bearerB, providerB, service, "submit").andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"));
		serviceAction(bearerA, providerA, service, "approve").andExpect(status().isForbidden());
		serviceAction(adminBearer, providerA, service, "approve").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SERVICE_STATE_CONFLICT"));
		serviceAction(adminBearer, pending, service, "approve").andExpect(status().isNotFound());
		assertEquals(1, catalogAuditCount(draft.path("revisionId").asText()));

		serviceAction(bearerA, providerA, service, "submit").andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("SUBMITTED"));
		serviceAction(bearerA, providerA, service, "submit").andExpect(status().isConflict());
		serviceAction(adminBearer, providerB, service, "approve").andExpect(status().isNotFound());
		serviceAction(adminBearer, providerA, service, "approve").andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("APPROVED"))
				.andExpect(jsonPath("$.revisionId").value(draft.path("revisionId").asText()));
		serviceAction(adminBearer, providerA, service, "approve").andExpect(status().isConflict());
		assertEquals(3, catalogAuditCount(draft.path("revisionId").asText()));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM service_catalog_audit_event
				WHERE revision_id = ? AND event_type = 'SERVICE_APPROVED'
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, UUID.fromString(draft.path("revisionId").asText()), admin));
	}

	/** @throws Exception if signing, request processing, or JSON decoding fails */
	@Test
	void stateAssignmentRequiresGlobalAdminAndAnApprovedServiceRevision() throws Exception {
		String admin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), admin);
		String adminBearer = signIn(admin).access();
		String owner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(adminBearer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(adminBearer, provider).path("temporaryPassword").asText());
		UUID state = assignmentState(true);
		UUID inactiveState = assignmentState(false);
		String scopedAdmin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, state_id)
				SELECT ?, id, 'state_admin', 'STATE', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), state, scopedAdmin);
		String scopedBearer = signIn(scopedAdmin).access();
		var draftResponse = mvc.perform(serviceDraft(ownerBearer, provider, "STATE-SUPPORT"))
				.andExpect(status().isCreated()).andReturn().getResponse();
		var draft = json.readTree(draftResponse.getContentAsString());
		String service = draft.path("id").asText();
		String revision = draft.path("revisionId").asText();

		assignState(adminBearer, provider, service, state).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SERVICE_NOT_APPROVED"));
		serviceAction(ownerBearer, provider, service, "submit").andExpect(status().isOk());
		assignState(adminBearer, provider, service, state).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SERVICE_NOT_APPROVED"));
		serviceAction(adminBearer, provider, service, "approve").andExpect(status().isOk());
		for (String denied : new String[]{ownerBearer, scopedBearer}) {
			assignState(denied, provider, service, state).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		mvc.perform(post("/api/v1/providers/{provider}/services/{service}/state-assignments", provider, service)
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("stateId", state))))
				.andExpect(status().isUnauthorized());
		assignState(adminBearer, provider, service, inactiveState).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STATE_INACTIVE"));
		assignState(adminBearer, provider, service, UUID.randomUUID()).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("STATE_NOT_FOUND"));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM state_service_assignment WHERE service_id = ?",
				Integer.class, UUID.fromString(service)));

		var response = assignState(adminBearer, provider, service, state).andExpect(status().isCreated())
				.andExpect(jsonPath("$.stateId").value(state.toString()))
				.andExpect(jsonPath("$.serviceId").value(service))
				.andExpect(jsonPath("$.revisionId").value(revision))
				.andExpect(jsonPath("$.status").value("ACTIVE")).andReturn().getResponse();
		UUID assignment = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
		assignState(adminBearer, provider, service, state).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STATE_ASSIGNMENT_CONFLICT"));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM state_service_assignment_event
				WHERE assignment_id = ? AND event_type = 'STATE_SERVICE_ASSIGNED'
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, assignment, admin));
	}

	/** @throws Exception if signing, request processing, or JSON decoding fails */
	@Test
	void districtAssignmentRequiresAnActiveParentInTheStateAdminsOwnBranch() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String globalBearer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(globalBearer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(globalBearer, provider).path("temporaryPassword").asText());
		String service = json.readTree(mvc.perform(serviceDraft(ownerBearer, provider, "DISTRICT-SUPPORT"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
		serviceAction(ownerBearer, provider, service, "submit").andExpect(status().isOk());
		serviceAction(globalBearer, provider, service, "approve").andExpect(status().isOk());

		UUID homeState = assignmentState(true);
		UUID otherState = assignmentState(true);
		UUID homeDistrict = assignmentDistrict(homeState, true);
		UUID otherDistrict = assignmentDistrict(otherState, true);
		UUID inactiveDistrict = assignmentDistrict(homeState, false);
		String admin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, state_id)
				SELECT ?, id, 'state_admin', 'STATE', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), homeState, admin);
		String stateBearer = signIn(admin).access();
		assignState(globalBearer, provider, service, otherState).andExpect(status().isCreated());

		assignDistrict(stateBearer, provider, service, otherDistrict).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("DISTRICT_NOT_FOUND"));
		assignDistrict(stateBearer, provider, service, inactiveDistrict).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("DISTRICT_NOT_FOUND"));
		assignDistrict(stateBearer, provider, service, homeDistrict).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_STATE_ASSIGNMENT_REQUIRED"));
		for (String denied : new String[]{globalBearer, ownerBearer}) {
			assignDistrict(denied, provider, service, homeDistrict).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}

		var parent = json.readTree(assignState(globalBearer, provider, service, homeState)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID parentId = UUID.fromString(parent.path("id").asText());
		jdbc.update("UPDATE state_service_assignment SET status = 'SUSPENDED' WHERE id = ?", parentId);
		assignDistrict(stateBearer, provider, service, homeDistrict).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_STATE_ASSIGNMENT_REQUIRED"));
		assertEquals(0, jdbc.queryForObject("""
				SELECT count(*) FROM district_service_assignment WHERE district_id IN (?, ?, ?)
				""", Integer.class, homeDistrict, otherDistrict, inactiveDistrict));

		jdbc.update("UPDATE state_service_assignment SET status = 'ACTIVE' WHERE id = ?", parentId);
		var created = assignDistrict(stateBearer, provider, service, homeDistrict).andExpect(status().isCreated())
				.andExpect(jsonPath("$.serviceId").value(service))
				.andExpect(jsonPath("$.stateAssignmentId").value(parentId.toString()))
				.andExpect(jsonPath("$.revisionId").value(parent.path("revisionId").asText()))
				.andExpect(jsonPath("$.stateId").value(homeState.toString()))
				.andExpect(jsonPath("$.districtId").value(homeDistrict.toString()))
				.andExpect(jsonPath("$.status").value("ACTIVE")).andReturn().getResponse();
		UUID assignment = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
		assignDistrict(stateBearer, provider, service, homeDistrict).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("DISTRICT_ASSIGNMENT_CONFLICT"));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM district_service_assignment_event
				WHERE assignment_id = ? AND event_type = 'DISTRICT_SERVICE_ASSIGNED'
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, assignment, admin));
	}

	/** Exercises the Taluka write API with scoped grants, active parent chains and transactionally recorded audit.
	 * @throws Exception when request processing or response parsing fails
	 */
	@Test
	void talukaAssignmentRequiresAnActiveParentInTheDistrictAdminsOwnBranch() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String globalBearer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(globalBearer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(globalBearer, provider).path("temporaryPassword").asText());
		String service = json.readTree(mvc.perform(serviceDraft(ownerBearer, provider, "TALUKA-SUPPORT"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
		serviceAction(ownerBearer, provider, service, "submit").andExpect(status().isOk());
		serviceAction(globalBearer, provider, service, "approve").andExpect(status().isOk());

		UUID state = assignmentState(true);
		UUID homeDistrict = assignmentDistrict(state, true);
		UUID siblingDistrict = assignmentDistrict(state, true);
		UUID homeTaluka = assignmentTaluka(homeDistrict, true);
		UUID siblingTaluka = assignmentTaluka(siblingDistrict, true);
		UUID inactiveTaluka = assignmentTaluka(homeDistrict, false);
		String stateAdmin = activatedAccount();
		String districtAdmin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, state_id)
				SELECT ?, id, 'state_admin', 'STATE', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), state, stateAdmin);
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, district_id)
				SELECT ?, id, 'district_admin', 'DISTRICT', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), homeDistrict, districtAdmin);
		String stateBearer = signIn(stateAdmin).access();
		String districtBearer = signIn(districtAdmin).access();

		var stateParent = json.readTree(assignState(globalBearer, provider, service, state)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID stateAssignment = UUID.fromString(stateParent.path("id").asText());
		assignDistrict(stateBearer, provider, service, siblingDistrict).andExpect(status().isCreated());
		assignTaluka(districtBearer, provider, service, siblingTaluka).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("TALUKA_NOT_FOUND"));
		assignTaluka(districtBearer, provider, service, inactiveTaluka).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("TALUKA_NOT_FOUND"));
		assignTaluka(districtBearer, provider, service, homeTaluka).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED"));
		for (String denied : new String[]{globalBearer, stateBearer, ownerBearer}) {
			assignTaluka(denied, provider, service, homeTaluka).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}

		var districtParent = json.readTree(assignDistrict(stateBearer, provider, service, homeDistrict)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID districtAssignment = UUID.fromString(districtParent.path("id").asText());
		jdbc.update("UPDATE district_service_assignment SET status = 'SUSPENDED' WHERE id = ?", districtAssignment);
		assignTaluka(districtBearer, provider, service, homeTaluka).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE district_service_assignment SET status = 'ACTIVE' WHERE id = ?", districtAssignment);
		jdbc.update("UPDATE state_service_assignment SET status = 'SUSPENDED' WHERE id = ?", stateAssignment);
		assignTaluka(districtBearer, provider, service, homeTaluka).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_DISTRICT_ASSIGNMENT_REQUIRED"));
		assertEquals(0, jdbc.queryForObject("""
				SELECT count(*) FROM taluka_service_assignment WHERE taluka_id IN (?, ?, ?)
				""", Integer.class, homeTaluka, siblingTaluka, inactiveTaluka));

		jdbc.update("UPDATE state_service_assignment SET status = 'ACTIVE' WHERE id = ?", stateAssignment);
		var created = assignTaluka(districtBearer, provider, service, homeTaluka).andExpect(status().isCreated())
				.andExpect(jsonPath("$.serviceId").value(service))
				.andExpect(jsonPath("$.districtAssignmentId").value(districtAssignment.toString()))
				.andExpect(jsonPath("$.revisionId").value(districtParent.path("revisionId").asText()))
				.andExpect(jsonPath("$.districtId").value(homeDistrict.toString()))
				.andExpect(jsonPath("$.talukaId").value(homeTaluka.toString()))
				.andExpect(jsonPath("$.status").value("ACTIVE")).andReturn().getResponse();
		UUID assignment = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
		assignTaluka(districtBearer, provider, service, homeTaluka).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("TALUKA_ASSIGNMENT_CONFLICT"));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM taluka_service_assignment_event
				WHERE assignment_id = ? AND event_type = 'TALUKA_SERVICE_ASSIGNED' AND correlation_id = ?
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, assignment, created.getHeader("X-Correlation-ID"), districtAdmin));
	}

	/** Verifies Village assignment scope, active ancestry, revision inheritance and audit on PostgreSQL.
	 * @throws Exception if a request or response decoding fails
	 */
	@Test
	void villageAssignmentRequiresAnActiveParentInTheTalukaAdminsOwnBranch() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String globalBearer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(globalBearer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(globalBearer, provider).path("temporaryPassword").asText());
		String service = json.readTree(mvc.perform(serviceDraft(ownerBearer, provider, "VILLAGE-SUPPORT"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
		serviceAction(ownerBearer, provider, service, "submit").andExpect(status().isOk());
		serviceAction(globalBearer, provider, service, "approve").andExpect(status().isOk());

		UUID state = assignmentState(true);
		UUID district = assignmentDistrict(state, true);
		UUID homeTaluka = assignmentTaluka(district, true);
		UUID siblingTaluka = assignmentTaluka(district, true);
		UUID homeVillage = assignmentVillage(homeTaluka, true);
		UUID siblingVillage = assignmentVillage(siblingTaluka, true);
		UUID inactiveVillage = assignmentVillage(homeTaluka, false);
		String stateAdmin = activatedAccount();
		String districtAdmin = activatedAccount();
		String talukaAdmin = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, state_id)
				SELECT ?, id, 'state_admin', 'STATE', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), state, stateAdmin);
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, district_id)
				SELECT ?, id, 'district_admin', 'DISTRICT', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), district, districtAdmin);
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind, taluka_id)
				SELECT ?, id, 'taluka_admin', 'TALUKA', ? FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), homeTaluka, talukaAdmin);
		String stateBearer = signIn(stateAdmin).access();
		String districtBearer = signIn(districtAdmin).access();
		String talukaBearer = signIn(talukaAdmin).access();
		var stateParent = json.readTree(assignState(globalBearer, provider, service, state)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID stateAssignment = UUID.fromString(stateParent.path("id").asText());
		var districtParent = json.readTree(assignDistrict(stateBearer, provider, service, district)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID districtAssignment = UUID.fromString(districtParent.path("id").asText());
		var siblingAssignment = json.readTree(assignTaluka(districtBearer, provider, service, siblingTaluka)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

		assignVillage(talukaBearer, provider, service, siblingVillage).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("VILLAGE_NOT_FOUND"));
		assignVillage(talukaBearer, provider, service, inactiveVillage).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("VILLAGE_NOT_FOUND"));
		assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_TALUKA_ASSIGNMENT_REQUIRED"));
		for (String denied : new String[]{globalBearer, stateBearer, districtBearer, ownerBearer}) {
			assignVillage(denied, provider, service, homeVillage).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}

		var talukaParent = json.readTree(assignTaluka(districtBearer, provider, service, homeTaluka)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID talukaAssignment = UUID.fromString(talukaParent.path("id").asText());
		jdbc.update("UPDATE taluka_service_assignment SET status = 'SUSPENDED' WHERE id = ?", talukaAssignment);
		assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_TALUKA_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE taluka_service_assignment SET status = 'ACTIVE' WHERE id = ?", talukaAssignment);
		jdbc.update("UPDATE district_service_assignment SET status = 'SUSPENDED' WHERE id = ?", districtAssignment);
		assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_TALUKA_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE district_service_assignment SET status = 'ACTIVE' WHERE id = ?", districtAssignment);
		jdbc.update("UPDATE state_service_assignment SET status = 'SUSPENDED' WHERE id = ?", stateAssignment);
		assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_TALUKA_ASSIGNMENT_REQUIRED"));
		assertEquals(0, jdbc.queryForObject("""
				SELECT count(*) FROM village_service_assignment WHERE village_id IN (?, ?, ?)
				""", Integer.class, homeVillage, siblingVillage, inactiveVillage));

		jdbc.update("UPDATE state_service_assignment SET status = 'ACTIVE' WHERE id = ?", stateAssignment);
		var created = assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isCreated())
				.andExpect(jsonPath("$.serviceId").value(service))
				.andExpect(jsonPath("$.talukaAssignmentId").value(talukaAssignment.toString()))
				.andExpect(jsonPath("$.revisionId").value(talukaParent.path("revisionId").asText()))
				.andExpect(jsonPath("$.talukaId").value(homeTaluka.toString()))
				.andExpect(jsonPath("$.villageId").value(homeVillage.toString()))
				.andExpect(jsonPath("$.status").value("ACTIVE")).andReturn().getResponse();
		UUID assignment = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
		assignVillage(talukaBearer, provider, service, homeVillage).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("VILLAGE_ASSIGNMENT_CONFLICT"));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM village_service_assignment_event
				WHERE assignment_id = ? AND event_type = 'VILLAGE_SERVICE_ASSIGNED' AND correlation_id = ?
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, assignment, created.getHeader("X-Correlation-ID"), talukaAdmin));

		UUID siblingParent = UUID.fromString(siblingAssignment.path("id").asText());
		UUID siblingVillageAssignment = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO village_service_assignment (id, taluka_assignment_id, taluka_id, village_id, status)
				VALUES (?, ?, ?, ?, 'SUSPENDED')
				""", siblingVillageAssignment, siblingParent, siblingTaluka, siblingVillage);
		for (String requested : new String[]{"ACTIVE", "SUSPENDED"}) {
			changeAssignment(talukaBearer, provider, service, "village", siblingVillageAssignment, requested, "Maintenance")
					.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ASSIGNMENT_NOT_FOUND"));
		}
		verifyAssignmentLifecycle(provider, service, globalBearer, stateBearer, districtBearer, talukaBearer,
				ownerBearer, global, stateAssignment, districtAssignment, talukaAssignment, assignment,
				homeVillage, siblingParent, siblingVillageAssignment, UUID.fromString(talukaParent.path("revisionId").asText()));
	}

	/** @param provider owning provider
	 * @param service assigned service
	 * @param globalBearer State assignment administrator
	 * @param stateBearer District assignment administrator
	 * @param districtBearer Taluka assignment administrator
	 * @param talukaBearer Village assignment administrator
	 * @param ownerBearer provider owner
	 * @param global global administrator login used to verify cascade audit attribution
	 * @param state State assignment UUID
	 * @param district District assignment UUID
	 * @param taluka Taluka assignment UUID
	 * @param village Village assignment UUID
	 * @param villageTarget assigned Village geography UUID
	 * @param sibling sibling Taluka assignment UUID
	 * @param siblingVillageAssignment sibling Village assignment UUID
	 * @param revision pinned revision UUID
	 * @throws Exception if request processing fails
	 */
	private void verifyAssignmentLifecycle(String provider, String service, String globalBearer, String stateBearer,
			String districtBearer, String talukaBearer, String ownerBearer, String global, UUID state, UUID district,
			UUID taluka, UUID village, UUID villageTarget, UUID sibling, UUID siblingVillageAssignment,
			UUID revision) throws Exception {
		String reason = "Scheduled maintenance";
		for (String denied : new String[]{globalBearer, stateBearer, districtBearer, ownerBearer}) {
			changeAssignment(denied, provider, service, "village", village, "SUSPENDED", reason)
					.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		}
		changeAssignment(talukaBearer, provider, service, "village", village, "SUSPENDED", "  ")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ASSIGNMENT_STATUS_INPUT"));
		changeAssignment(talukaBearer, provider, service, "village", village, "REVOKED", reason)
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ASSIGNMENT_STATUS_INPUT"));
		changeAssignment(talukaBearer, UUID.randomUUID().toString(), service, "village", village, "SUSPENDED", reason)
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ASSIGNMENT_NOT_FOUND"));

		String route = "/api/v1/providers/{provider}/services/{service}/assignments/{level}/{assignment}/status";
		String staleStateTag = mvc.perform(get(route, provider, service, "state", state).param("status", "SUSPENDED")
				.header("Authorization", "Bearer " + globalBearer))
				.andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.exists(HttpHeaders.ETAG)).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		String talukaTag = mvc.perform(get(route, provider, service, "taluka", taluka).param("status", "SUSPENDED")
				.header("Authorization", "Bearer " + districtBearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.descendantIds.length()").value(1))
				.andExpect(jsonPath("$.descendantIds[0]").value(village.toString()))
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		changeAssignment(districtBearer, provider, service, "taluka", taluka, "SUSPENDED", reason, "*")
				.andExpect(status().isPreconditionFailed()).andExpect(jsonPath("$.code").value("ASSIGNMENT_CASCADE_PREVIEW_CHANGED"));
		changeAssignment(districtBearer, provider, service, "taluka", taluka, "SUSPENDED", "  " + reason + "  ", talukaTag)
				.andExpect(status().isOk()).andExpect(jsonPath("$.updatedDescendantCount").value(1));
		assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM taluka_service_assignment WHERE id = ?", String.class, sibling));

		changeAssignment(globalBearer, provider, service, "state", state, "SUSPENDED", reason, staleStateTag)
				.andExpect(status().isPreconditionFailed()).andExpect(jsonPath("$.code").value("ASSIGNMENT_CASCADE_PREVIEW_CHANGED"));
		String stateSuspendTag = mvc.perform(get(route, provider, service, "state", state).param("status", "SUSPENDED")
				.header("Authorization", "Bearer " + globalBearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.descendantIds",
						org.hamcrest.Matchers.containsInAnyOrder(district.toString(), sibling.toString())))
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		changeAssignment(globalBearer, provider, service, "state", state, "SUSPENDED", reason)
				.andExpect(status().isPreconditionRequired()).andExpect(jsonPath("$.code").value("ASSIGNMENT_CASCADE_CONFIRMATION_REQUIRED"));
		changeAssignment(globalBearer, provider, service, "state", state, "SUSPENDED", reason, stateSuspendTag)
				.andExpect(status().isOk()).andExpect(jsonPath("$.updatedDescendantCount").value(2));
		changeAssignment(globalBearer, provider, service, "state", state, "SUSPENDED", reason)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ASSIGNMENT_STATUS_CONFLICT"));

		changeAssignment(stateBearer, provider, service, "district", district, "ACTIVE", reason)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACTIVE_PARENT_ASSIGNMENT_REQUIRED"));
		changeAssignment(talukaBearer, provider, service, "village", village, "ACTIVE", reason)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACTIVE_PARENT_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE village SET active = false WHERE id = ?", villageTarget);
		changeAssignment(globalBearer, provider, service, "state", state, "ACTIVE", reason)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ASSIGNMENT_REACTIVATION_UNAVAILABLE"));
		assertEquals("SUSPENDED", jdbc.queryForObject("SELECT status FROM state_service_assignment WHERE id = ?", String.class, state));
		jdbc.update("UPDATE village SET active = true WHERE id = ?", villageTarget);
		String stateActivateTag = mvc.perform(get(route, provider, service, "state", state).param("status", "ACTIVE")
				.header("Authorization", "Bearer " + globalBearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.descendantIds",
						org.hamcrest.Matchers.containsInAnyOrder(district.toString(), sibling.toString(), taluka.toString(),
								village.toString(), siblingVillageAssignment.toString())))
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		var reactivated = changeAssignment(globalBearer, provider, service, "state", state, "ACTIVE", "Maintenance complete",
				stateActivateTag)
				.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(state.toString()))
				.andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.revisionId").value(revision.toString()))
				.andExpect(jsonPath("$.transitionVersion").value(2)).andExpect(jsonPath("$.updatedDescendantCount").value(5))
				.andReturn().getResponse();
		assertEquals(6, jdbc.queryForObject("""
				SELECT count(*) FROM service_assignment_lifecycle WHERE root_id = ? AND status = 'ACTIVE'
				""", Integer.class, state));
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM village_service_assignment_event WHERE assignment_id = ?",
				Integer.class, village));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM village_service_assignment_event
				WHERE assignment_id = ? AND target_id = ? AND parent_assignment_id = ? AND reason = ?
				  AND transition_version = 2 AND event_type = 'VILLAGE_SERVICE_ASSIGNMENT_REACTIVATED'
				  AND previous_status = 'SUSPENDED' AND resulting_status = 'ACTIVE' AND correlation_id = ?
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, village, villageTarget, taluka, "Maintenance complete",
				reactivated.getHeader("X-Correlation-ID"), global));
		changeAssignment(talukaBearer, provider, service, "village", village, "SUSPENDED", reason)
				.andExpect(status().isOk()).andExpect(jsonPath("$.updatedDescendantCount").value(0));
		changeAssignment(talukaBearer, provider, service, "village", village, "ACTIVE", reason)
				.andExpect(status().isOk()).andExpect(jsonPath("$.updatedDescendantCount").value(0));
	}

	/** @param bearer test access token
	 * @param provider route provider UUID
	 * @param service route service UUID
	 * @param level geography level
	 * @param assignment assignment UUID
	 * @param next requested status
	 * @param reason submitted audit reason
	 * @param ifMatch optional entity tag from the preview
	 * @return response assertions
	 * @throws Exception if request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions changeAssignment(String bearer, String provider, String service,
			String level, UUID assignment, String next, String reason, String... ifMatch) throws Exception {
		var request = patch("/api/v1/providers/{provider}/services/{service}/assignments/{level}/{assignment}/status",
				provider, service, level, assignment)
				.header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("status", next, "reason", reason)));
		if (ifMatch.length > 0) {
			request.header(HttpHeaders.IF_MATCH, ifMatch[0]);
		}
		return mvc.perform(request);
	}

	/** Verifies asset registration scope, coverage, code namespaces and transactional audit on PostgreSQL.
	 * @throws Exception if request processing or response decoding fails
	 */
	@Test
	void registersAssetsOnlyForTheOwningProviderAndAnActivelyAssignedVillage() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String globalBearer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String otherOwner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(globalBearer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String otherProvider = onboardProvider(globalBearer, "IN-DEMO", UUID.randomUUID().toString(), otherOwner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(globalBearer, provider).path("temporaryPassword").asText());
		String otherBearer = activateOwnerAndSignIn(otherOwner, activateProvider(globalBearer, otherProvider).path("temporaryPassword").asText());
		String service = approvedAssetService(globalBearer, ownerBearer, provider, "ASSET-SUPPORT");
		String secondService = approvedAssetService(globalBearer, ownerBearer, provider, "OTHER-ASSET-SUPPORT");
		String foreignService = approvedAssetService(globalBearer, otherBearer, otherProvider, "ASSET-SUPPORT");

		UUID state = assignmentState(true);
		UUID district = assignmentDistrict(state, true);
		UUID taluka = assignmentTaluka(district, true);
		UUID village = assignmentVillage(taluka, true);
		UUID secondVillage = assignmentVillage(taluka, true);
		UUID unassignedVillage = assignmentVillage(taluka, true);
		String code = "Sensor-001";
		for (String denied : new String[]{globalBearer, otherBearer}) {
			registerAsset(denied, provider, service, village, code).andExpect(status().isNotFound())
					.andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		}
		registerAsset(ownerBearer, provider, foreignService, village, code).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"));
		registerAsset(ownerBearer, provider, service, village, "bad code").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_ASSET_INPUT"));
		registerAsset(ownerBearer, provider, service, village, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));

		UUID assignment = createAssetCoverage(globalBearer, provider, service, state, district, taluka, village);
		createAssetCoverage(globalBearer, provider, secondService, state, district, taluka, village);
		createAssetCoverage(globalBearer, otherProvider, foreignService, state, district, taluka, unassignedVillage);
		registerAsset(ownerBearer, provider, service, unassignedVillage, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE village_service_assignment SET status = 'SUSPENDED' WHERE id = ?", assignment);
		registerAsset(ownerBearer, provider, service, village, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE village_service_assignment SET status = 'ACTIVE' WHERE id = ?", assignment);
		jdbc.update("""
				UPDATE state_service_assignment SET status = 'SUSPENDED' WHERE service_id = ? AND state_id = ?
				""", UUID.fromString(service), state);
		registerAsset(ownerBearer, provider, service, village, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));
		jdbc.update("""
				UPDATE state_service_assignment SET status = 'ACTIVE' WHERE service_id = ? AND state_id = ?
				""", UUID.fromString(service), state);
		jdbc.update("UPDATE district SET active = false WHERE id = ?", district);
		registerAsset(ownerBearer, provider, service, village, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));
		jdbc.update("UPDATE district SET active = true WHERE id = ?", district);
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM asset WHERE provider_id = ?",
				Integer.class, UUID.fromString(provider)));

		var created = registerAsset(ownerBearer, provider, service, village, "  " + code + " ")
				.andExpect(status().isCreated()).andExpect(jsonPath("$.providerId").value(provider))
				.andExpect(jsonPath("$.serviceId").value(service)).andExpect(jsonPath("$.villageId").value(village.toString()))
				.andExpect(jsonPath("$.externalAssetCode").value(code)).andExpect(jsonPath("$.category").value("SENSOR"))
				.andExpect(jsonPath("$.name").value("Water level sensor")).andExpect(jsonPath("$.status").value("ACTIVE"))
				.andReturn().getResponse();
		UUID asset = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
		jdbc.update("""
				INSERT INTO village_service_assignment (id, taluka_assignment_id, taluka_id, village_id, status)
				SELECT ?, taluka_assignment_id, taluka_id, ?, 'ACTIVE' FROM village_service_assignment WHERE id = ?
				""", UUID.randomUUID(), secondVillage, assignment);
		registerAsset(ownerBearer, provider, service, secondVillage, code).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ASSET_CODE_CONFLICT"));
		registerAsset(ownerBearer, provider, service, secondVillage, "sensor-001").andExpect(status().isCreated());
		registerAsset(ownerBearer, provider, secondService, village, code).andExpect(status().isCreated());
		registerAsset(otherBearer, otherProvider, foreignService, unassignedVillage, code).andExpect(status().isCreated());
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM asset_registration_event
				WHERE asset_id = ? AND village_assignment_id = ? AND event_type = 'ASSET_REGISTERED' AND correlation_id = ?
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, asset, assignment, created.getHeader("X-Correlation-ID"), owner));
		assertEquals(4, jdbc.queryForObject("""
				SELECT count(*) FROM asset_registration_event e JOIN asset a ON a.id = e.asset_id
				WHERE a.provider_id IN (?, ?)
				""", Integer.class, UUID.fromString(provider), UUID.fromString(otherProvider)));
	}

	/** Verifies KPI permissions, validation, immutable history and effective dates with PostgreSQL.
	 * @throws Exception if requests or response decoding fail
	 */
	@Test
	void schedulesApprovedKpiVersionsWithoutChangingEffectiveSchemaOrCrossingProviderScope() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String reviewer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String other = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(reviewer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String otherProvider = onboardProvider(reviewer, "IN-DEMO", UUID.randomUUID().toString(), other);
		String bearer = activateOwnerAndSignIn(owner, activateProvider(reviewer, provider).path("temporaryPassword").asText());
		String otherBearer = activateOwnerAndSignIn(other, activateProvider(reviewer, otherProvider).path("temporaryPassword").asText());
		String service = approvedAssetService(reviewer, bearer, provider, "KPI-SUPPORT");
		String anotherService = approvedAssetService(reviewer, bearer, provider, "KPI-OTHER");
		String base = "/api/v1/providers/" + provider + "/services/" + service + "/kpi-definitions";
		var schema = kpiNumericSchema("Water depth", "cm", 200);
		var initial = Map.of("code", " water_level ", "schema", schema);
		kpiRequest(otherBearer, base, initial).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		var invalidSchema = Map.of("name", "Water depth", "valueType", "BOOLEAN", "unit", "cm", "required", true,
				"sensitivity", "INTERNAL", "aggregation", Map.of("method", "SUM", "weighting", "NONE", "nullHandling", "SKIP"));
		kpiRequest(bearer, base, Map.of("code", "INVALID", "schema", invalidSchema))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KPI_SCHEMA"));
		var misspelledRule = new java.util.HashMap<>(schema);
		misspelledRule.put("validation", Map.of("minimun", 0, "maximum", 200));
		kpiRequest(bearer, base, Map.of("code", "INVALID", "schema", misspelledRule))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
		var reversedBounds = new java.util.HashMap<>(schema);
		reversedBounds.put("validation", Map.of("minimum", 200, "maximum", 0));
		kpiRequest(bearer, base, Map.of("code", "INVALID", "schema", reversedBounds))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KPI_SCHEMA"));

		var draft = json.readTree(kpiRequest(bearer, base, initial).andExpect(status().isCreated())
				.andExpect(jsonPath("$.code").value("WATER_LEVEL")).andExpect(jsonPath("$.version").value(1))
				.andExpect(jsonPath("$.status").value("DRAFT")).andReturn().getResponse().getContentAsString());
		String definitionId = draft.path("definitionId").asText();
		String versions = base + "/" + definitionId + "/versions";
		kpiRequest(bearer, base, initial).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KPI_CODE_CONFLICT"));
		kpiRequest(bearer, base.replace(service, anotherService) + "/" + definitionId + "/versions", schema)
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("KPI_DEFINITION_NOT_FOUND"));
		mvc.perform(get(versions).header("Authorization", "Bearer " + otherBearer)).andExpect(status().isNotFound());
		kpiRequest(reviewer, versions + "/1/approve", Map.of()).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("KPI_VERSION_STATE_CONFLICT"));
		kpiRequest(bearer, versions + "/1/submit", null).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("SUBMITTED"));
		mvc.perform(get(base).header("Authorization", "Bearer " + reviewer)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].effectiveVersion").doesNotExist());
		kpiRequest(bearer, versions + "/1/approve", Map.of()).andExpect(status().isForbidden());
		kpiRequest(reviewer, versions + "/1/approve", Map.of("effectiveFrom", "2020-01-01T00:00:00Z"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KPI_EFFECTIVE_FROM_CONFLICT"));
		kpiRequest(reviewer, versions + "/1/approve", Map.of()).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.effectiveFrom").isString());
		kpiRequest(bearer, versions, kpiNumericSchema("Water depth", "m", 2)).andExpect(status().isCreated())
				.andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.schema.unit").value("m"));
		kpiRequest(bearer, versions + "/2/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, versions + "/2/approve", Map.of("effectiveFrom", "2099-01-01T00:00:00Z"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.effectiveFrom").value("2099-01-01T00:00:00Z"));
		mvc.perform(get(base).header("Authorization", "Bearer " + bearer)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].effectiveVersion").value(1));
		mvc.perform(get(versions).header("Authorization", "Bearer " + reviewer)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].schema.unit").value("m")).andExpect(jsonPath("$.items[1].schema.unit").value("cm"))
				.andExpect(jsonPath("$.items[1].schema.validation.maximum").value(200));
		kpiRequest(reviewer, versions + "/2/approve", Map.of()).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("KPI_VERSION_STATE_CONFLICT"));
		kpiRequest(bearer, versions, schema).andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(3));
		kpiRequest(bearer, versions + "/3/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, versions + "/3/approve", Map.of("effectiveFrom", "2098-01-01T00:00:00Z"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KPI_EFFECTIVE_FROM_CONFLICT"));

		var ratio = Map.of("name", "Relative depth", "valueType", "DECIMAL", "unit", "1", "required", false,
				"sensitivity", "INTERNAL", "aggregation", Map.of("method", "RATIO", "weighting", "NONE", "nullHandling", "SKIP",
						"numeratorCode", "water_level", "denominatorCode", "reference_level"));
		var ratioDraft = json.readTree(kpiRequest(bearer, base, Map.of("code", "RELATIVE_DEPTH", "schema", ratio))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		String ratioVersion = base + "/" + ratioDraft.path("definitionId").asText() + "/versions/1";
		kpiRequest(bearer, ratioVersion + "/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, ratioVersion + "/approve", Map.of()).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("KPI_RATIO_INPUTS_REQUIRED"));
		var reference = json.readTree(kpiRequest(bearer, base, Map.of("code", "REFERENCE_LEVEL", "schema", schema))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		String referenceVersion = base + "/" + reference.path("definitionId").asText() + "/versions/1";
		kpiRequest(bearer, referenceVersion + "/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, referenceVersion + "/approve", Map.of()).andExpect(status().isOk());
		kpiRequest(reviewer, ratioVersion + "/approve", Map.of()).andExpect(status().isOk())
				.andExpect(jsonPath("$.schema.aggregation.denominatorCode").value("REFERENCE_LEVEL"));
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM kpi_definition_event WHERE version_id = ?",
				Integer.class, UUID.fromString(draft.path("id").asText())));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM kpi_definition_event
				WHERE version_id = ? AND event_type = 'KPI_VERSION_APPROVED'
				  AND actor_account_id = (SELECT id FROM account WHERE login_identifier = ?)
				""", Integer.class, UUID.fromString(draft.path("id").asText()), global));
	}

	/** Verifies API key scope, event-time KPI validation, retry and revocation against PostgreSQL.
	 * @throws Exception if request processing or response decoding fails
	 */
	@Test
	void ingestsScopedKpiValuesExactlyOnceAndReplaysAcrossRotation() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String reviewer = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String foreignOwner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(reviewer, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String foreignProvider = onboardProvider(reviewer, "IN-DEMO", UUID.randomUUID().toString(), foreignOwner);
		String bearer = activateOwnerAndSignIn(owner, activateProvider(reviewer, provider).path("temporaryPassword").asText());
		String foreignBearer = activateOwnerAndSignIn(foreignOwner,
				activateProvider(reviewer, foreignProvider).path("temporaryPassword").asText());
		String service = approvedAssetService(reviewer, bearer, provider, "KPI-INGEST");
		String otherService = approvedAssetService(reviewer, bearer, provider, "KPI-OTHER");
		String foreignService = approvedAssetService(reviewer, foreignBearer, foreignProvider, "KPI-INGEST");
		String servicePath = "/api/v1/providers/" + provider + "/services/" + service;
		String keyPath = servicePath + "/api-keys";
		var keyInput = Map.of("name", "station-primary", "expiresInDays", 30);
		kpiRequest(foreignBearer, keyPath, keyInput).andExpect(status().isNotFound());
		var first = json.readTree(kpiRequest(bearer, keyPath, keyInput).andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString());
		String credential = "ApiKey " + first.path("apiKey").asText();
		UUID keyId = UUID.fromString(first.path("id").asText());
		assertEquals(32, jdbc.queryForObject("SELECT octet_length(secret_hash) FROM integration_api_key WHERE id = ?",
				Integer.class, keyId));
		var other = json.readTree(kpiRequest(bearer, "/api/v1/providers/" + provider + "/services/" + otherService + "/api-keys",
				keyInput).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		var foreign = json.readTree(kpiRequest(foreignBearer, "/api/v1/providers/" + foreignProvider + "/services/" + foreignService
				+ "/api-keys", keyInput).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

		UUID state = assignmentState(true);
		UUID district = assignmentDistrict(state, true);
		UUID taluka = assignmentTaluka(district, true);
		UUID village = assignmentVillage(taluka, true);
		UUID villageAssignment = createAssetCoverage(reviewer, provider, service, state, district, taluka, village);
		registerAsset(bearer, provider, service, village, "Station-001").andExpect(status().isCreated());
		String definitions = servicePath + "/kpi-definitions";
		var draft = json.readTree(kpiRequest(bearer, definitions,
				Map.of("code", "WATER_LEVEL", "schema", kpiNumericSchema("Water level", "cm", 200)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		String versions = definitions + "/" + draft.path("definitionId").asText() + "/versions";
		kpiRequest(bearer, versions + "/1/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, versions + "/1/approve", Map.of()).andExpect(status().isOk());
		kpiRequest(bearer, versions, kpiNumericSchema("Water level", "m", 2)).andExpect(status().isCreated());
		kpiRequest(bearer, versions + "/2/submit", null).andExpect(status().isOk());
		kpiRequest(reviewer, versions + "/2/approve", Map.of("effectiveFrom", "2099-01-01T00:00:00Z"))
				.andExpect(status().isOk());

		String integration = "/api/v1/integrations/services/KPI-INGEST";
		String recordedAt = jdbc.queryForObject("SELECT statement_timestamp() + interval '1 second'", OffsetDateTime.class)
				.toInstant().toString();
		var observation = Map.of("schemaVersion", 1, "idempotencyKey", "station-1", "recordedAt", recordedAt,
				"assetCode", "Station-001", "values", Map.of("water_level", 84.5), "units", Map.of("WATER_LEVEL", "cm"));
		String body = json.writeValueAsString(observation);
		ingestionRequest("Bearer " + bearer, integration, body).andExpect(status().isUnauthorized());
		ingestionRequest("ApiKey " + other.path("apiKey").asText(), integration, body).andExpect(status().isUnauthorized());
		ingestionRequest("ApiKey " + foreign.path("apiKey").asText(), integration, body).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ASSET_NOT_FOUND"));
		ingestionRequest(credential, integration, " ".repeat(65_537)).andExpect(status().isPayloadTooLarge());
		ingestionRequest(credential, integration, body.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KPI_ENVELOPE"));
		ingestionRequest(credential, integration, body.replace(recordedAt, "2020-01-01T00:00:00Z"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("TIMESTAMP_OUTSIDE_WINDOW"));
		ingestionRequest(credential, integration, body.replace("84.5", "201"))
				.andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_KPI_VALUE"));
		ingestionRequest(credential, integration, body.replace("\"cm\"", "\"m\""))
				.andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KPI_UNIT_MISMATCH"));
		ingestionRequest(credential, integration, body.replace("water_level", "other_kpi").replace("WATER_LEVEL", "OTHER_KPI"))
				.andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("REQUIRED_KPI_MISSING"));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM kpi_ingestion_receipt WHERE service_id = ?",
				Integer.class, UUID.fromString(service)));

		var accepted = ingestionRequest(credential, integration, body).andExpect(status().isAccepted())
				.andExpect(jsonPath("$.readingCount").value(1)).andReturn().getResponse();
		String original = accepted.getContentAsString();
		UUID receipt = UUID.fromString(json.readTree(original).path("id").asText());
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM kpi_reading WHERE receipt_id = ? AND definition_version_id = ?
				  AND value = '84.5'::jsonb AND unit = 'cm'
				""", Integer.class, receipt, UUID.fromString(draft.path("id").asText())));
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM kpi_ingestion_outbox WHERE receipt_id = ? AND event_type = 'KPI_READINGS_ACCEPTED'
				""", Integer.class, receipt));
		ingestionRequest(credential, integration, body.replace("84.5", "84.50")).andExpect(status().isAccepted())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Idempotency-Replayed", "true"))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json(original));
		ingestionRequest(credential, integration, body.replace("84.5", "85.5")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
		mvc.perform(get(integration + "/kpi-receipts/" + receipt).header("Authorization", credential))
				.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(receipt.toString()));
		mvc.perform(get(integration + "/kpi-receipts/" + receipt).header("Authorization", "ApiKey " + foreign.path("apiKey").asText()))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RECEIPT_NOT_FOUND"));
		jdbc.update("UPDATE village_service_assignment SET status = 'SUSPENDED' WHERE id = ?", villageAssignment);
		ingestionRequest(credential, integration, body.replace("station-1", "station-2")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED"));

		var replacement = json.readTree(kpiRequest(bearer, keyPath, Map.of("name", "station-replacement"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		String replacementCredential = "ApiKey " + replacement.path("apiKey").asText();
		ingestionRequest(replacementCredential, integration, body).andExpect(status().isAccepted())
				.andExpect(jsonPath("$.id").value(receipt.toString()));
		kpiRequest(bearer, keyPath + "/" + keyId + "/revoke", Map.of("reason", "Rotation complete"))
				.andExpect(status().isNoContent());
		ingestionRequest(credential, integration, body).andExpect(status().isUnauthorized());
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM kpi_ingestion_receipt WHERE service_id = ?",
				Integer.class, UUID.fromString(service)));

		// Historic accepted readings remain available while coverage is suspended.
		String assetId = json.readTree(original).path("assetId").asText();
		String assetPath = "/assets/" + assetId + "/kpi-readings/latest";
		mvc.perform(get(servicePath + assetPath).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].value").value(84.5));
		mvc.perform(get(servicePath + assetPath)).andExpect(status().isUnauthorized());
		mvc.perform(get(servicePath + assetPath).header("Authorization", replacementCredential)).andExpect(status().isUnauthorized());
		for (String denied : new String[]{foreignBearer, reviewer}) {
			mvc.perform(get(servicePath + assetPath).header("Authorization", "Bearer " + denied))
					.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		}
		mvc.perform(get("/api/v1/providers/" + foreignProvider + "/services/" + foreignService + assetPath)
				.header("Authorization", "Bearer " + foreignBearer)).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ASSET_NOT_FOUND"));
		mvc.perform(get("/api/v1/providers/" + provider + "/services/" + otherService + assetPath)
				.header("Authorization", "Bearer " + bearer)).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ASSET_NOT_FOUND"));

		jdbc.update("UPDATE village_service_assignment SET status = 'ACTIVE' WHERE id = ?", villageAssignment);
		String earlier = java.time.Instant.parse(recordedAt).minusMillis(500).toString();
		ingestionRequest(replacementCredential, integration, body.replace("station-1", "station-late")
				.replace(recordedAt, earlier).replace("84.5", "42")).andExpect(status().isAccepted());
		mvc.perform(get(servicePath + assetPath).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.assetId").value(assetId))
				.andExpect(jsonPath("$.externalAssetCode").value("Station-001"))
				.andExpect(jsonPath("$.windowStart").isString()).andExpect(jsonPath("$.windowEnd").isString())
				.andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].code").value("WATER_LEVEL"))
				.andExpect(jsonPath("$.items[0].recordedAt").value(recordedAt))
				.andExpect(jsonPath("$.items[0].ingestedAt").isString()).andExpect(jsonPath("$.items[0].value").value(84.5))
				.andExpect(jsonPath("$.items[0].unit").value("cm"))
				.andExpect(jsonPath("$.items[0].definitionVersionId").value(draft.path("id").asText()))
				.andExpect(jsonPath("$.items[0].definitionVersion").value(1));
		var emptyAsset = json.readTree(registerAsset(bearer, provider, service, village, "Station-No-Readings")
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		mvc.perform(get(servicePath + "/assets/" + emptyAsset.path("id").asText() + "/kpi-readings/latest")
				.header("Authorization", "Bearer " + bearer)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());
		jdbc.update("""
				UPDATE kpi_ingestion_rate SET requests = 120, window_start = statement_timestamp() + INTERVAL '1 minute'
				WHERE provider_id = ? AND service_id = ?
				""", UUID.fromString(provider), UUID.fromString(service));
		ingestionRequest(replacementCredential, integration, body).andExpect(status().isTooManyRequests());

		String services = "/api/v1/providers/" + provider + "/services";
		mvc.perform(get(services).param("limit", "1").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].code").value("KPI-INGEST")).andExpect(jsonPath("$.hasNext").value(true));
		mvc.perform(get(services).param("limit", "1").param("offset", "1").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(otherService))
				.andExpect(jsonPath("$.hasNext").value(false));
		mvc.perform(get(services).param("limit", "101").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
		mvc.perform(get(servicePath).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.code").value("KPI-INGEST"))
				.andExpect(jsonPath("$.status").value("APPROVED"));
		mvc.perform(get(servicePath + "/village-assignments").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].villageId").value(village.toString()))
				.andExpect(jsonPath("$.items[0].villageName").value("Assignment Test Village"))
				.andExpect(jsonPath("$.items[0].activeCoverage").value(true));
		mvc.perform(get(servicePath + "/assets").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].externalAssetCode").value("Station-001"));
		mvc.perform(get(servicePath + "/assets/" + assetId).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(assetId))
				.andExpect(jsonPath("$.villageId").value(village.toString()));
		mvc.perform(get(services + "/" + otherService + "/assets/" + assetId).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ASSET_NOT_FOUND"));

		var visibleKeys = mvc.perform(get(keyPath).header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].id").value(replacement.path("id").asText()))
				.andExpect(jsonPath("$.items[0].status").value("ACTIVE")).andExpect(jsonPath("$.items[0].lastUsedAt").isString())
				.andExpect(jsonPath("$.items[1].id").value(keyId.toString())).andExpect(jsonPath("$.items[1].status").value("REVOKED"))
				.andReturn().getResponse().getContentAsString();
		for (var item : json.readTree(visibleKeys).path("items")) {
			assertEquals(false, item.has("apiKey") || item.has("secretHash") || item.has("secret_hash"));
		}
		UUID oldKey = UUID.fromString(other.path("id").asText());
		jdbc.update("""
				UPDATE integration_api_key
				SET created_at = statement_timestamp() - INTERVAL '32 days', expires_at = statement_timestamp() - INTERVAL '1 day'
				WHERE id = ?
				""", oldKey);
		mvc.perform(get(services + "/" + otherService + "/api-keys").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(oldKey.toString()))
				.andExpect(jsonPath("$.items[0].status").value("EXPIRED"));

		mvc.perform(get(servicePath + "/kpi-receipts").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[1].id").value(receipt.toString()))
				.andExpect(jsonPath("$.items[1].assetId").value(assetId));
		mvc.perform(get(services + "/" + otherService + "/kpi-receipts").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		for (String path : java.util.List.of(services, servicePath, servicePath + "/village-assignments", keyPath,
				servicePath + "/assets", servicePath + "/assets/" + assetId, servicePath + "/kpi-receipts")) {
			mvc.perform(get(path).header("Authorization", "Bearer " + foreignBearer)).andExpect(status().isNotFound())
					.andExpect(jsonPath("$.code").value("PROVIDER_NOT_FOUND"));
		}
		mvc.perform(get(keyPath).header("Authorization", replacementCredential)).andExpect(status().isUnauthorized());
	}

	/** Verifies public allowlisting, citizen session separation, and live booking prechecks.
	 * @throws Exception if a request or response decoding fails
	 */
	@Test
	void publishesOnlyActiveVillageServicesAndChecksCitizenBookingEligibility() throws Exception {
		String global = activatedAccount();
		jdbc.update("""
				INSERT INTO access_grant (id, account_id, role_code, scope_kind)
				SELECT ?, id, 'super_admin', 'GLOBAL' FROM account WHERE login_identifier = ?
				""", UUID.randomUUID(), global);
		String admin = signIn(global).access();
		String owner = UUID.randomUUID() + "@example.test";
		String provider = onboardProvider(admin, "IN-DEMO", UUID.randomUUID().toString(), owner);
		String ownerBearer = activateOwnerAndSignIn(owner, activateProvider(admin, provider).path("temporaryPassword").asText());
		String service = approvedAssetService(admin, ownerBearer, provider, "CITIZEN-SUPPORT");
		String internalService = approvedAssetService(admin, ownerBearer, provider, "INTERNAL-SUPPORT");
		UUID state = assignmentState(true);
		UUID district = assignmentDistrict(state, true);
		UUID taluka = assignmentTaluka(district, true);
		UUID village = assignmentVillage(taluka, true);
		UUID otherVillage = assignmentVillage(taluka, true);
		UUID inactiveVillage = assignmentVillage(taluka, false);
		UUID assignment = createAssetCoverage(admin, provider, service, state, district, taluka, village);
		createAssetCoverage(admin, provider, internalService, state, district, taluka, village);

		String publicServices = "/api/v1/public/villages/" + village + "/services";
		mvc.perform(get("/api/v1/public/villages").param("q", village.toString())).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].id").value(village.toString()))
				.andExpect(jsonPath("$.items[0].districtName").value("Assignment Test District"));
		mvc.perform(get("/api/v1/public/villages/" + inactiveVillage + "/services")).andExpect(status().isNotFound());
		mvc.perform(get(publicServices)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

		String settings = "/api/v1/providers/" + provider + "/services/" + service + "/village-assignments/" + assignment
				+ "/citizen-settings";
		var publication = Map.of("publicName", "Water support", "publicSummary", "Book a water support consultation",
				"published", true, "bookingEnabled", true);
		citizenPut(settings, ownerBearer, publication).andExpect(status().isForbidden());
		citizenPut(settings.replace(service, internalService), admin, publication).andExpect(status().isNotFound());
		citizenPut(settings, admin, publication).andExpect(status().isOk()).andExpect(jsonPath("$.published").value(true));
		mvc.perform(get(publicServices)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].assignmentId").value(assignment.toString()))
				.andExpect(jsonPath("$.items[0].name").value("Water support")).andExpect(jsonPath("$.items[0].bookingReady").value(false))
				.andExpect(jsonPath("$.items[0].providerId").doesNotExist()).andExpect(jsonPath("$.items[0].revisionId").doesNotExist())
				.andExpect(jsonPath("$.items[0].assetId").doesNotExist());

		String citizenEmail = UUID.randomUUID() + "@example.test";
		String phone = "9" + String.format(java.util.Locale.ROOT, "%09d",
				java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000_000));
		String register = "/api/v1/citizens/register";
		String citizenPassword = "Dv6abc";
		var signup = Map.of("email", citizenEmail.toUpperCase(java.util.Locale.ROOT), "phoneNumber", phone,
				"fullName", " Test Resident ", "password", citizenPassword, "villageId", village);
		var tooShort = new java.util.HashMap<>(signup);
		tooShort.put("password", "Dv5ab");
		mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(tooShort)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CITIZEN_REGISTRATION"));
		var created = mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(signup)))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.email").value(citizenEmail))
				.andExpect(jsonPath("$.phoneNumber").value("+91" + phone)).andExpect(jsonPath("$.fullName").value("Test Resident"))
				.andExpect(jsonPath("$.password").doesNotExist())
				.andExpect(jsonPath("$.selectedVillageId").value(village.toString())).andReturn().getResponse();
		String citizenId = json.readTree(created.getContentAsString()).path("citizenId").asText();
		jdbc.execute("SET CONSTRAINTS citizen_contact_account_id_fkey IMMEDIATE");
		jdbc.execute("SET CONSTRAINTS citizen_contact_account_id_fkey DEFERRED");
		mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(signup)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CITIZEN_CONTACT_UNAVAILABLE"));
		var duplicatePhone = new java.util.HashMap<>(signup);
		duplicatePhone.put("email", UUID.randomUUID() + "@example.test");
		duplicatePhone.put("phoneNumber", "+91" + phone);
		mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(duplicatePhone)))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CITIZEN_CONTACT_UNAVAILABLE"));
		mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
				Map.of("email", UUID.randomUUID() + "@example.test", "phoneNumber", phone, "fullName", "Inactive Resident",
						"password", REPLACEMENT, "villageId", inactiveVillage))))
				.andExpect(status().isNotFound());
		mvc.perform(post(register).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
				Map.of("email", UUID.randomUUID() + "@example.test", "phoneNumber", "123", "fullName", "Invalid Phone",
						"password", REPLACEMENT, "villageId", village))))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CITIZEN_REGISTRATION"));
		var login = mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("email", citizenEmail.toUpperCase(java.util.Locale.ROOT), "password", citizenPassword))))
				.andExpect(status().isOk()).andExpect(jsonPath("$.expiresIn").value(300)).andReturn().getResponse();
		String citizen = json.readTree(login.getContentAsString()).path("accessToken").asText();
		var phoneLogin = mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("phoneNumber", "+91" + phone, "password", citizenPassword))))
				.andExpect(status().isOk()).andReturn().getResponse();
		String phoneBearer = json.readTree(phoneLogin.getContentAsString()).path("accessToken").asText();
		mvc.perform(get("/api/v1/citizens/me").header("Authorization", "Bearer " + phoneBearer)).andExpect(status().isOk())
				.andExpect(jsonPath("$.citizenId").value(citizenId)).andExpect(jsonPath("$.email").value(citizenEmail));
		mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("phoneNumber", phone, "password", "wrong-password"))))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("email", citizenEmail, "phoneNumber", phone, "password", citizenPassword))))
				.andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/citizens/me").header("Authorization", "Bearer " + admin)).andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/citizens/me").header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.citizenId").value(citizenId));
		mvc.perform(get("/api/v1/villages/" + village).header("Authorization", "Bearer " + citizen))
				.andExpect(status().isNotFound());
		citizenPut(settings, citizen, publication).andExpect(status().isForbidden());

		String eligibility = "/api/v1/citizens/me/villages/" + village + "/services/" + assignment + "/booking-eligibility";
		mvc.perform(get(eligibility)).andExpect(status().isUnauthorized());
		mvc.perform(get(eligibility).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.eligible").value(false)).andExpect(jsonPath("$.reason").value("ACTIVE_ASSET_REQUIRED"));
		registerAsset(ownerBearer, provider, service, village, "CITIZEN-STATION").andExpect(status().isCreated());
		mvc.perform(get(eligibility).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.eligible").value(true)).andExpect(jsonPath("$.reason").value("ELIGIBLE"));
		String slotRoute = "/api/v1/providers/" + provider + "/services/" + service + "/village-assignments/" + assignment
				+ "/appointment-slots";
		String startsAt = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString();
		String endsAt = java.time.Instant.parse(startsAt).plus(java.time.Duration.ofMinutes(30)).toString();
		var slotInput = Map.of("startsAt", startsAt, "endsAt", endsAt);
		mvc.perform(post(slotRoute).header("Authorization", "Bearer " + citizen).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(slotInput))).andExpect(status().isNotFound());
		var slotResponse = mvc.perform(post(slotRoute).header("Authorization", "Bearer " + ownerBearer)
				.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(slotInput)))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.startsAt").value(startsAt)).andReturn().getResponse();
		String slot = json.readTree(slotResponse.getContentAsString()).path("id").asText();
		mvc.perform(post(slotRoute).header("Authorization", "Bearer " + ownerBearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(slotInput))).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_CONFLICT"));
		String availableSlots = "/api/v1/citizens/me/villages/" + village + "/services/" + assignment
				+ "/appointment-slots";
		mvc.perform(get(availableSlots).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].id").value(slot));
		String appointments = "/api/v1/citizens/me/villages/" + village + "/services/" + assignment + "/appointments";
		var bookingInput = Map.of("slotId", slot);
		mvc.perform(post(appointments).header("Authorization", "Bearer " + citizen).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(bookingInput))).andExpect(status().isCreated())
				.andExpect(jsonPath("$.slotId").value(slot)).andExpect(jsonPath("$.status").value("BOOKED"));
		mvc.perform(get(availableSlots).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());
		mvc.perform(post(appointments).header("Authorization", "Bearer " + citizen).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(bookingInput))).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("APPOINTMENT_SLOT_ALREADY_BOOKED"));
		citizenPut("/api/v1/citizens/me/village", citizen, Map.of("villageId", otherVillage)).andExpect(status().isOk())
				.andExpect(jsonPath("$.selectedVillageId").value(otherVillage.toString()));
		mvc.perform(get(eligibility).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.reason").value("VILLAGE_MISMATCH"));
		citizenPut("/api/v1/citizens/me/village", citizen, Map.of("villageId", village)).andExpect(status().isOk());
		citizenPut(settings, admin, Map.of("publicName", "Water support", "published", true, "bookingEnabled", false))
				.andExpect(status().isOk());
		mvc.perform(get(eligibility).header("Authorization", "Bearer " + citizen)).andExpect(status().isOk())
				.andExpect(jsonPath("$.reason").value("BOOKING_DISABLED"));
		jdbc.update("UPDATE state_service_assignment SET status = 'SUSPENDED' WHERE service_id = ? AND state_id = ?",
				UUID.fromString(service), state);
		mvc.perform(get(publicServices)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		mvc.perform(get(eligibility).header("Authorization", "Bearer " + citizen)).andExpect(status().isNotFound());
		jdbc.update("UPDATE state_service_assignment SET status = 'ACTIVE' WHERE service_id = ? AND state_id = ?",
				UUID.fromString(service), state);
		citizenPut(settings, admin, Map.of("publicName", "Water support", "published", false, "bookingEnabled", false))
				.andExpect(status().isOk());
		mvc.perform(get(publicServices)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM citizen_service_settings_event WHERE assignment_id = ?",
				Integer.class, assignment));
	}

	/** Verifies the one-time contact upgrade preserves a legacy citizen's ID and Village.
	 * @throws Exception if requests or decoding fail
	 */
	@Test
	void upgradesLegacyCitizenToEmailAndPhoneWithoutCreatingAnotherAccount() throws Exception {
		UUID state = assignmentState(true);
		UUID district = assignmentDistrict(state, true);
		UUID taluka = assignmentTaluka(district, true);
		UUID village = assignmentVillage(taluka, true);
		UUID account = UUID.randomUUID();
		String username = "legacy-" + account.toString().substring(0, 8);
		jdbc.update("""
				INSERT INTO account (id, login_identifier, password_hash, status, password_change_required)
				VALUES (?, ?, ?, 'ACTIVE', false)
				""", account, "citizen:" + username, passwords.encode(REPLACEMENT));
		jdbc.update("INSERT INTO citizen_access_grant (account_id) VALUES (?)", account);
		jdbc.update("INSERT INTO citizen_profile (account_id, selected_village_id) VALUES (?, ?)", account, village);
		String email = UUID.randomUUID() + "@example.test";
		String phone = "+919" + String.format(java.util.Locale.ROOT, "%09d",
				java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000_000));
		String uri = "/api/v1/citizens/complete-registration";
		var payload = Map.of("username", username, "password", REPLACEMENT, "fullName", "Legacy Resident",
				"email", email, "phoneNumber", phone);
		mvc.perform(post(uri).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
				Map.of("username", username, "password", "incorrect-password", "fullName", "Legacy Resident",
						"email", email, "phoneNumber", phone)))).andExpect(status().isUnauthorized());
		mvc.perform(post(uri).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.citizenId").value(account.toString()))
				.andExpect(jsonPath("$.selectedVillageId").value(village.toString()))
				.andExpect(jsonPath("$.fullName").value("Legacy Resident"));
		mvc.perform(post(uri).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload)))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
				Map.of("username", username, "password", REPLACEMENT)))).andExpect(status().isUnauthorized());
		var signed = mvc.perform(post("/api/v1/citizens/login").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
				Map.of("email", email, "password", REPLACEMENT)))).andExpect(status().isOk()).andReturn().getResponse();
		String bearer = json.readTree(signed.getContentAsString()).path("accessToken").asText();
		mvc.perform(get("/api/v1/citizens/me").header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.citizenId").value(account.toString()))
				.andExpect(jsonPath("$.phoneNumber").value(phone));
	}

	/** @param route destination URI
	 * @param bearer authenticated access token
	 * @param input JSON payload
	 * @return response assertions
	 * @throws Exception when request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions citizenPut(String route, String bearer, Object input)
			throws Exception {
		return mvc.perform(put(route).header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(input)));
	}

	/** @param authorization credentials to send
	 * @param integration integration service root
	 * @param body observation JSON
	 * @return MockMvc response assertions
	 * @throws Exception when request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions ingestionRequest(String authorization, String integration, String body)
			throws Exception {
		return mvc.perform(post(integration + "/kpi-readings").header("Authorization", authorization)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	/** @param name KPI display name
	 * @param unit numeric unit symbol
	 * @param maximum inclusive upper bound
	 * @return valid decimal KPI schema
	 */
	private Map<String, Object> kpiNumericSchema(String name, String unit, int maximum) {
		return Map.of("name", name, "valueType", "DECIMAL", "unit", unit, "required", true, "sensitivity", "INTERNAL",
				"validation", Map.of("minimum", 0, "maximum", maximum),
				"aggregation", Map.of("method", "AVG", "weighting", "SAMPLE_COUNT", "nullHandling", "SKIP"));
	}

	/** @param bearer authenticated test access token
	 * @param route target endpoint
	 * @param body JSON request body or null for a bodyless action
	 * @return response assertions
	 * @throws Exception if the request fails
	 */
	private org.springframework.test.web.servlet.ResultActions kpiRequest(String bearer, String route, Object body) throws Exception {
		var request = post(route).header("Authorization", "Bearer " + bearer);
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
		}
		return mvc.perform(request);
	}

	/** @param globalBearer service approver
	 * @param ownerBearer service owner
	 * @param provider owning provider UUID
	 * @param code service code in the provider's namespace
	 * @return approved service UUID
	 * @throws Exception if a setup request or response decoding fails
	 */
	private String approvedAssetService(String globalBearer, String ownerBearer, String provider, String code) throws Exception {
		String service = json.readTree(mvc.perform(serviceDraft(ownerBearer, provider, code))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
		serviceAction(ownerBearer, provider, service, "submit").andExpect(status().isOk());
		serviceAction(globalBearer, provider, service, "approve").andExpect(status().isOk());
		return service;
	}

	/** @param globalBearer State assignment administrator
	 * @param provider owning provider UUID
	 * @param service approved service UUID
	 * @param state containing State
	 * @param district containing District
	 * @param taluka containing Taluka
	 * @param village assigned Village
	 * @return synthetic Village assignment UUID
	 * @throws Exception if the State assignment request or response decoding fails
	 */
	private UUID createAssetCoverage(String globalBearer, String provider, String service, UUID state, UUID district,
			UUID taluka, UUID village) throws Exception {
		var parent = json.readTree(assignState(globalBearer, provider, service, state)
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
		UUID villageAssignment = UUID.randomUUID();
		jdbc.update("""
				WITH district_assignment AS (
					INSERT INTO district_service_assignment (id, state_assignment_id, state_id, district_id, status)
					VALUES (?, ?, ?, ?, 'ACTIVE') RETURNING id
				), taluka_assignment AS (
					INSERT INTO taluka_service_assignment (id, district_assignment_id, district_id, taluka_id, status)
					SELECT ?, id, ?, ?, 'ACTIVE' FROM district_assignment RETURNING id
				)
				INSERT INTO village_service_assignment (id, taluka_assignment_id, taluka_id, village_id, status)
				SELECT ?, id, ?, ?, 'ACTIVE' FROM taluka_assignment
				""", UUID.randomUUID(), UUID.fromString(parent.path("id").asText()), state, district, UUID.randomUUID(),
				district, taluka, villageAssignment, taluka, village);
		return villageAssignment;
	}

	/** @param bearer authenticated test access token
	 * @param provider owning provider UUID from the route
	 * @param service requested service UUID
	 * @param village primary Village UUID
	 * @param code submitted external asset code
	 * @return response assertions
	 * @throws Exception if the request fails
	 */
	private org.springframework.test.web.servlet.ResultActions registerAsset(String bearer, String provider, String service,
			UUID village, String code) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/assets", provider, service)
				.header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("villageId", village, "externalAssetCode", code,
						"name", "Water level sensor", "category", "SENSOR"))));
	}

	/** @param taluka containing Taluka
	 * @param active whether the Village is active
	 * @return synthetic Village UUID
	 */
	private UUID assignmentVillage(UUID taluka, boolean active) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO village (id, taluka_id, code, name, active) VALUES (?, ?, ?, 'Assignment Test Village', ?)",
				id, taluka, id.toString(), active);
		return id;
	}

	/** @param bearer test access token
	 * @param provider route provider UUID
	 * @param service route service UUID
	 * @param village requested Village UUID
	 * @return response assertions
	 * @throws Exception if request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions assignVillage(
			String bearer, String provider, String service, UUID village) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/village-assignments", provider, service)
				.header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("villageId", village))));
	}

	/** @param district containing District
	 * @param active whether the Taluka is active
	 * @return the synthetic Taluka identifier
	 */
	private UUID assignmentTaluka(UUID district, boolean active) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO taluka (id, district_id, code, name, active) VALUES (?, ?, ?, 'Assignment Test Taluka', ?)",
				id, district, id.toString(), active);
		return id;
	}

	/** @param bearer test access token
	 * @param provider route provider UUID
	 * @param service route service UUID
	 * @param taluka requested Taluka UUID
	 * @return response assertions
	 * @throws Exception if request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions assignTaluka(
			String bearer, String provider, String service, UUID taluka) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/taluka-assignments", provider, service)
				.header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("talukaId", taluka))));
	}

	/** @param state containing State
	 * @param active whether the District is active
	 * @return the synthetic District ID
	 */
	private UUID assignmentDistrict(UUID state, boolean active) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO district (id, state_id, code, name, active) VALUES (?, ?, ?, 'Assignment Test District', ?)",
				id, state, id.toString(), active);
		return id;
	}

	/** @param bearer test access token
	 * @param provider route provider UUID
	 * @param service route service UUID
	 * @param district requested District UUID
	 * @return response assertions
	 * @throws Exception if request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions assignDistrict(
			String bearer, String provider, String service, UUID district) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/district-assignments", provider, service)
				.header("Authorization", "Bearer " + bearer).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("districtId", district))));
	}

	/** @param active active status of the synthetic State
	 * @return inserted State identifier
	 */
	private UUID assignmentState(boolean active) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO state (id, code, name, active) VALUES (?, ?, 'Assignment Test State', ?)",
				id, id.toString(), active);
		return id;
	}

	/** @param bearer access token
	 * @param provider route Provider UUID
	 * @param service route service UUID
	 * @param state target State UUID
	 * @return response assertions
	 * @throws Exception when request processing fails
	 */
	private org.springframework.test.web.servlet.ResultActions assignState(
			String bearer, String provider, String service, UUID state) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/state-assignments", provider, service)
				.header("Authorization", "Bearer " + bearer)
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("stateId", state))));
	}

	/** @param bearer caller access token
	 * @param provider owning provider ID
	 * @param code proposed service code
	 * @return draft request
	 */
	private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder serviceDraft(
			String bearer, String provider, String code) {
		return post("/api/v1/providers/{id}/services", provider).header("Authorization", "Bearer " + bearer)
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("code", code, "name", "Rural Support")));
	}

	/** @param bearer actor access token
	 * @param provider target provider ID
	 * @param service target service ID
	 * @param action Catalog transition to request
	 * @return HTTP assertions
	 * @throws Exception when the request fails
	 */
	private org.springframework.test.web.servlet.ResultActions serviceAction(
			String bearer, String provider, String service, String action) throws Exception {
		return mvc.perform(post("/api/v1/providers/{provider}/services/{service}/" + action, provider, service)
				.header("Authorization", "Bearer " + bearer));
	}

	/** @param revisionId revision identifier in the HTTP projection
	 * @return committed audit count visible to this test transaction
	 */
	private int catalogAuditCount(String revisionId) {
		return jdbc.queryForObject("SELECT count(*) FROM service_catalog_audit_event WHERE revision_id = ?",
				Integer.class, UUID.fromString(revisionId));
	}

	/** @param bearer authenticated access token
	 * @param authority provider issuing register
	 * @param number provider registration number
	 * @param owner nominated email
	 * @return HTTP onboarding request
	 */
	private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder providerOnboarding(
			String bearer, String authority, String number, String owner) {
		return post("/api/v1/providers/onboarding").header("Authorization", "Bearer " + bearer)
				.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
						"legalName", "Example Test Provider", "registrationAuthority", authority,
						"registrationNumber", number, "contactName", "Test Contact",
						"contactEmail", "contact@example.test", "ownerEmail", owner)));
	}

	/** @param bearer global access token
	 * @param authority provider issuing register
	 * @param number provider registration number
	 * @param owner nominated email
	 * @return provider UUID text
	 * @throws Exception when onboarding fails
	 */
	private String onboardProvider(String bearer, String authority, String number, String owner) throws Exception {
		var response = mvc.perform(providerOnboarding(bearer, authority, number, owner))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_VERIFICATION"))
				.andReturn().getResponse();
		return json.readTree(response.getContentAsString()).path("id").asText();
	}

	/** @param bearer global access token
	 * @param provider provider UUID text
	 * @return activation response with a temporary owner credential
	 * @throws Exception when activation fails
	 */
	private tools.jackson.databind.JsonNode activateProvider(String bearer, String provider) throws Exception {
		var response = mvc.perform(post("/api/v1/providers/{id}/activate", provider)
				.header("Authorization", "Bearer " + bearer))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.passwordChangeRequired").value(true)).andReturn().getResponse();
		return json.readTree(response.getContentAsString());
	}

	/** @param email provider owner login
	 * @param temporary first-use credential
	 * @return verified access token after initial password change
	 * @throws Exception when a request fails
	 */
	private String activateOwnerAndSignIn(String email, String temporary) throws Exception {
		mvc.perform(post("/api/v1/auth/initial-password").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Change(email, temporary, REPLACEMENT))))
				.andExpect(status().isNoContent());
		return signIn(email).access();
	}

	/** @param bearer access token
	 * @param provider requested provider UUID text
	 * @return response assertions
	 * @throws Exception when the request fails
	 */
	private org.springframework.test.web.servlet.ResultActions providerRead(String bearer, String provider) throws Exception {
		return mvc.perform(get("/api/v1/providers/{id}", provider).header("Authorization", "Bearer " + bearer));
	}

	/** @throws Exception if signing, JSON decoding or request processing fails */
	@Test
	void rotatesOnceAndRevokesOnlyTheReusedTokenFamily() throws Exception {
		String email = activatedAccount();
		var original = signIn(email);
		var independent = signIn(email);
		var rotatedResponse = mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
				.header("Authorization", "Bearer stale-access-token")
				.content(json.writeValueAsString(new Refresh(original.refresh()))))
				.andExpect(status().isOk()).andReturn().getResponse();
		var rotated = tokens(rotatedResponse.getContentAsString());
		org.junit.jupiter.api.Assertions.assertNotEquals(original.refresh(), rotated.refresh());
		villageRequest(rotated.access()).andExpect(status().isNotFound());
		rejectedRefresh(original.refresh());
		villageRequest(original.access()).andExpect(status().isUnauthorized());
		villageRequest(rotated.access()).andExpect(status().isUnauthorized());
		rejectedRefresh(rotated.refresh());
		villageRequest(independent.access()).andExpect(status().isNotFound());
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event e JOIN account a ON a.id = e.subject_id
				WHERE a.login_identifier = ? AND e.event_type = 'REFRESH_TOKEN_REUSED'
				""", Integer.class, email));
	}

	/** @throws Exception if signing, JSON decoding or request processing fails */
	@Test
	void logoutIsIdempotentAndRevokesAccessAndRefreshImmediately() throws Exception {
		String email = activatedAccount();
		var pair = signIn(email);
		villageRequest(pair.access()).andExpect(status().isNotFound());
		String body = json.writeValueAsString(new Refresh(pair.refresh()));
		for (int attempt = 0; attempt < 2; attempt++) {
			mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isNoContent());
		}
		villageRequest(pair.access()).andExpect(status().isUnauthorized());
		rejectedRefresh(pair.refresh());
		assertEquals(1, jdbc.queryForObject("""
				SELECT count(*) FROM identity_security_event e JOIN account a ON a.id = e.subject_id
				WHERE a.login_identifier = ? AND e.event_type = 'SESSION_LOGGED_OUT'
				""", Integer.class, email));
	}

	/** @throws Exception if a logout request cannot be executed */
	@Test
	void logoutRejectsInvalidRequestFormatWithoutReturningInternalError() throws Exception {
		mvc.perform(post("/api/v1/auth/logout").content("{}"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
		mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.TEXT_PLAIN).content("{}"))
				.andExpect(status().isUnsupportedMediaType());
		mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
		mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REQUIRED"));
	}

	/** @return temporary account email */
	private String activatedAccount() {
		String email = UUID.randomUUID() + "@example.test";
		jdbc.update("""
				INSERT INTO account (id, login_identifier, password_hash, status, password_change_required)
				VALUES (?, ?, ?, 'ACTIVE', false)
				""", UUID.randomUUID(), email, passwords.encode(REPLACEMENT));
		return email;
	}

	/** @param email temporary account email
	 * @return issued pair
	 * @throws Exception if the request or decoding fails
	 */
	private Pair signIn(String email) throws Exception {
		var result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.header("Authorization", "Bearer stale-access-token")
				.content(json.writeValueAsString(new Credentials(email, REPLACEMENT))))
				.andExpect(status().isOk()).andReturn().getResponse();
		return tokens(result.getContentAsString());
	}

	/** @param body JSON response body
	 * @return parsed pair
	 */
	private Pair tokens(String body) {
		var payload = json.readTree(body);
		return new Pair(payload.path("accessToken").asText(), payload.path("refreshToken").asText());
	}

	/** @param refresh opaque refresh credential
	 * @throws Exception if the request fails
	 */
	private void rejectedRefresh(String refresh) throws Exception {
		mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(new Refresh(refresh))))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
	}

	/** @param access signed access token
	 * @return response assertions
	 * @throws Exception if the request fails
	 */
	private org.springframework.test.web.servlet.ResultActions villageRequest(String access) throws Exception {
		return mvc.perform(get("/api/v1/villages/{id}", UUID.randomUUID()).header("Authorization", "Bearer " + access));
	}

	/** @param refreshToken test renewal credential */
	private record Refresh(String refreshToken) {}

	/** @param access test access token
	 * @param refresh test refresh token
	 */
	private record Pair(String access, String refresh) {}

	/**
	 * @return temporary verifier and signing-key file
	 * @throws IllegalStateException if the key or protected file cannot be created
	 */
	private static SigningFixture createSigningFixture() {
		try {
			var generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			var keys = generator.generateKeyPair();
			var file = Files.createTempFile("dv-test-signing-", ".der",
					PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
			file.toFile().deleteOnExit();
			Files.write(file, keys.getPrivate().getEncoded());
			return new SigningFixture(Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()), file);
		}
		catch (java.io.IOException | java.security.GeneralSecurityException exception) {
			throw new IllegalStateException("Cannot create login test signing key", exception);
		}
	}

	/** @param publicKey test verifier key
	 * @param privateFile test signing key path
	 */
	private record SigningFixture(String publicKey, Path privateFile) {}

	/** @param email test identifier
	 * @param password synthetic test credential
	 */
	private record Credentials(String email, String password) {}

	/** @param email test identifier
	 * @param initialPassword synthetic initial credential
	 * @param newPassword synthetic replacement credential
	 */
	private record Change(String email, String initialPassword, String newPassword) {}
}
