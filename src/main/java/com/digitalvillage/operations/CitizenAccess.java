package com.digitalvillage.operations;

import java.util.List;
import java.util.UUID;

import com.digitalvillage.citizen.application.CitizenDirectory;
import com.digitalvillage.citizen.application.CitizenDirectory.Settings;
import com.digitalvillage.citizen.application.CitizenDirectory.VisibleService;
import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.geography.application.AssignedVillageDirectory;
import com.digitalvillage.geography.application.AssignedVillageDirectory.PublicVillage;
import com.digitalvillage.identityaccess.application.AdministratorSessions.Tokens;
import com.digitalvillage.identityaccess.application.CitizenIdentity;
import com.digitalvillage.identityaccess.application.CredentialRules;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Level;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates citizen enrollment, scoped public discovery and booking prechecks. */
@Service
@Transactional
public class CitizenAccess {
	private final CitizenIdentity identity;
	private final CitizenDirectory citizens;
	private final AssignedVillageDirectory villages;
	private final AdministratorDelegationTargets geography;
	private final ProviderAccess access;
	private final CatalogDirectory catalog;
	private final AssignmentLifecycleDirectory assignments;

	/** @param identity citizen account and session operations
	 * @param citizens citizen profile and publication data
	 * @param villages public Village metadata
	 * @param geography geography activity checks
	 * @param access Identity grants for publication
	 * @param catalog service ownership
	 * @param assignments verified Village assignment lookup
	 */
	public CitizenAccess(CitizenIdentity identity, CitizenDirectory citizens, AssignedVillageDirectory villages,
			AdministratorDelegationTargets geography, ProviderAccess access, CatalogDirectory catalog,
			AssignmentLifecycleDirectory assignments) {
		this.identity = identity;
		this.citizens = citizens;
		this.villages = villages;
		this.geography = geography;
		this.access = access;
		this.catalog = catalog;
		this.assignments = assignments;
	}

	/** @param name submitted full name
	 * @param email desired citizen login email
	 * @param phoneNumber desired citizen login phone number
	 * @param password requested initial password
	 * @param village selected Village preference
	 * @param source direct peer address
	 * @return created citizen profile or safe failure
	 */
	public Result<Profile> register(String name, String email, String phoneNumber, String password, UUID village, String source) {
		String fullName = normalizeName(name);
		var contact = identity.normalizeContact(email, phoneNumber);
		if (fullName == null || contact == null || password == null || !CredentialRules.acceptableCitizen(password)) {
			return failure(Outcome.INVALID_REGISTRATION);
		}
		if (!identity.admitSignup(source)) {
			return failure(Outcome.RATE_LIMITED);
		}
		if (!geography.lockActiveVillage(village)) {
			return failure(Outcome.VILLAGE_NOT_FOUND);
		}
		UUID account = identity.create(contact, password);
		if (account == null) {
			return failure(Outcome.CONTACT_UNAVAILABLE);
		}
		citizens.createProfile(account, village, fullName);
		return new Result<>(Outcome.OK, new Profile(account, fullName, contact.email(), contact.phoneNumber(), village));
	}

	/** @param email citizen login email, or null for phone login
	 * @param phoneNumber citizen login phone, or null for email login
	 * @param password submitted password
	 * @param source direct peer address
	 * @return issued session or a safe error
	 */
	public Result<Tokens> login(String email, String phoneNumber, String password, String source) {
		var login = identity.login(email, phoneNumber, password, source);
		return switch (login.outcome()) {
			case OK -> new Result<>(Outcome.OK, login.tokens());
			case INVALID, CONTACT_UNAVAILABLE -> failure(Outcome.INVALID_CREDENTIALS);
			case LIMITED -> failure(Outcome.RATE_LIMITED);
			case UNAVAILABLE -> failure(Outcome.TOKEN_UNAVAILABLE);
		};
	}

	/** @param username existing username from the prior registration API
	 * @param password current password for that legacy account
	 * @param name citizen's full name
	 * @param email desired citizen login email
	 * @param phoneNumber desired citizen login phone number
	 * @param source direct peer address
	 * @return existing profile completed in place, or a safe failure
	 */
	public Result<Profile> completeRegistration(String username, String password, String name, String email, String phoneNumber,
			String source) {
		String fullName = normalizeName(name);
		var contact = identity.normalizeContact(email, phoneNumber);
		if (fullName == null || contact == null) {
			return failure(Outcome.INVALID_REGISTRATION);
		}
		var upgrade = identity.upgrade(username, password, contact, source);
		return switch (upgrade.outcome()) {
			case OK -> new Result<>(Outcome.OK, new Profile(upgrade.accountId(), fullName, contact.email(), contact.phoneNumber(),
					citizens.completeProfile(upgrade.accountId(), fullName)));
			case INVALID -> failure(Outcome.INVALID_CREDENTIALS);
			case LIMITED -> failure(Outcome.RATE_LIMITED);
			case CONTACT_UNAVAILABLE -> failure(Outcome.CONTACT_UNAVAILABLE);
			case UNAVAILABLE -> failure(Outcome.TOKEN_UNAVAILABLE);
		};
	}

	/** @param actor authenticated account
	 * @return the caller's own citizen profile or safe failure
	 */
	public Result<Profile> profile(UUID actor) {
		var contact = identity.lockContact(actor);
		if (contact == null) {
			return failure(Outcome.FORBIDDEN);
		}
		var profile = citizens.profile(actor);
		return profile == null ? failure(Outcome.FORBIDDEN) : new Result<>(Outcome.OK,
				new Profile(actor, profile.fullName(), contact.email(), contact.phoneNumber(), profile.selectedVillageId()));
	}

	/** @param actor authenticated account
	 * @param village desired active Village
	 * @return the caller's updated profile or safe failure
	 */
	public Result<Profile> selectVillage(UUID actor, UUID village) {
		var current = profile(actor);
		if (current.outcome() != Outcome.OK) {
			return current;
		}
		if (!geography.lockActiveVillage(village)) {
			return failure(Outcome.VILLAGE_NOT_FOUND);
		}
		var profile = current.body();
		return citizens.selectVillage(actor, village)
				? new Result<>(Outcome.OK, new Profile(actor, profile.fullName(), profile.email(), profile.phoneNumber(), village))
				: failure(Outcome.FORBIDDEN);
	}

	/** @param search optional public geographic search text
	 * @param limit page size
	 * @param offset number of matches to skip
	 * @return active Village page
	 */
	public Result<Page<PublicVillage>> villages(String search, int limit, int offset) {
		return new Result<>(Outcome.OK, page(villages.publicVillages(search, limit + 1, offset), limit, offset));
	}

	/** @param village Village selected in the public route
	 * @param limit page size
	 * @param offset number of matches to skip
	 * @return published Village offerings or a concealed Village lookup error
	 */
	public Result<Page<PublicService>> services(UUID village, int limit, int offset) {
		if (!geography.lockActiveVillage(village)) {
			return failure(Outcome.VILLAGE_NOT_FOUND);
		}
		var services = citizens.services(village, limit + 1, offset).stream().map(service ->
				new PublicService(service.assignmentId(), service.name(), service.summary(),
						service.bookingEnabled() && service.activeAsset())).toList();
		return new Result<>(Outcome.OK, page(services, limit, offset));
	}

	/** @param actor authenticated citizen account
	 * @param village requested Village
	 * @param assignment selected public service option
	 * @return citizen-specific precheck or safe failure
	 */
	public Result<Eligibility> eligibility(UUID actor, UUID village, UUID assignment) {
		var caller = profile(actor);
		if (caller.outcome() != Outcome.OK) {
			return failure(caller.outcome());
		}
		VisibleService service = citizens.service(village, assignment);
		if (service == null) {
			return failure(Outcome.VILLAGE_SERVICE_NOT_FOUND);
		}
		BookingReason reason;
		if (!village.equals(caller.body().selectedVillageId())) {
			reason = BookingReason.VILLAGE_MISMATCH;
		}
		else if (!service.bookingEnabled()) {
			reason = BookingReason.BOOKING_DISABLED;
		}
		else {
			reason = service.activeAsset() ? BookingReason.ELIGIBLE : BookingReason.ACTIVE_ASSET_REQUIRED;
		}
		return new Result<>(Outcome.OK, new Eligibility(assignment, village, reason == BookingReason.ELIGIBLE, reason));
	}

	/** @param actor authenticated publisher
	 * @param provider owning provider UUID
	 * @param service owning Catalog service UUID
	 * @param settings validated publication settings
	 * @param correlationId request audit reference
	 * @return saved configuration or a concealed lookup failure
	 */
	public Result<Settings> publish(UUID actor, UUID provider, UUID service, Settings settings, String correlationId) {
		if (!access.lockGlobalGrant(actor, WritePermission.CITIZEN_SERVICE_PUBLISH)) {
			return failure(Outcome.FORBIDDEN);
		}
		if (!catalog.lockService(provider, service) || assignments.find(Level.VILLAGE, service, settings.assignmentId()) == null) {
			return failure(Outcome.VILLAGE_SERVICE_NOT_FOUND);
		}
		citizens.saveSettings(settings, actor, correlationId);
		return new Result<>(Outcome.OK, settings);
	}

	/** @param input citizen's submitted full name
	 * @return usable full name or null when invalid
	 */
	private String normalizeName(String input) {
		if (input == null) {
			return null;
		}
		String name = input.strip();
		return name.isEmpty() || name.codePointCount(0, name.length()) > 160 || name.codePoints().anyMatch(Character::isISOControl)
				? null : name;
	}

	/** @param <T> result body type
	 * @param outcome safe failure outcome
	 * @return failure without payload */
	private <T> Result<T> failure(Outcome outcome) {
		return new Result<>(outcome, null);
	}

	/** @param <T> item type
	 * @param rows bounded query result with optional lookahead
	 * @param limit requested size
	 * @param offset requested offset
	 * @return public result page */
	private <T> Page<T> page(List<T> rows, int limit, int offset) {
		return new Page<>(List.copyOf(rows.subList(0, Math.min(rows.size(), limit))), limit, offset, rows.size() > limit);
	}

	/** Safe API outcomes for citizen operations. */
	public enum Outcome {
		OK, INVALID_REGISTRATION, CONTACT_UNAVAILABLE, RATE_LIMITED, VILLAGE_NOT_FOUND, INVALID_CREDENTIALS,
		TOKEN_UNAVAILABLE, FORBIDDEN, VILLAGE_SERVICE_NOT_FOUND
	}

	/** Reasons for citizen booking precheck results. */
	public enum BookingReason { ELIGIBLE, VILLAGE_MISMATCH, BOOKING_DISABLED, ACTIVE_ASSET_REQUIRED }

	/** @param citizenId caller's own account UUID
	 * @param fullName citizen's full name
	 * @param email citizen's login email
	 * @param phoneNumber citizen's canonical login phone
	 * @param selectedVillageId selected Village preference
	 */
	public record Profile(UUID citizenId, String fullName, String email, String phoneNumber, UUID selectedVillageId) {}

	/** @param assignmentId selectable Village service UUID
	 * @param name public service name
	 * @param summary optional public summary
	 * @param bookingReady whether booking is enabled and an active asset is present in this Village
	 */
	public record PublicService(UUID assignmentId, String name, String summary, boolean bookingReady) {}

	/** @param assignmentId public Village service selected by the citizen
	 * @param villageId Village in the selected route
	 * @param eligible whether the citizen and service pass the precheck
	 * @param reason stable decision reason
	 */
	public record Eligibility(UUID assignmentId, UUID villageId, boolean eligible, BookingReason reason) {}

	/** @param <T> page item type
	 * @param items returned page
	 * @param limit requested size
	 * @param offset requested offset
	 * @param hasNext whether additional items are available
	 */
	public record Page<T>(List<T> items, int limit, int offset, boolean hasNext) {}

	/** @param <T> body type
	 * @param outcome operation outcome
	 * @param body successful response */
	public record Result<T>(Outcome outcome, T body) {}
}
