package com.digitalvillage.operations;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.digitalvillage.appointment.application.AppointmentDirectory;
import com.digitalvillage.appointment.application.AppointmentDirectory.Booking;
import com.digitalvillage.appointment.application.AppointmentDirectory.Slot;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Level;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Status;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates provider availability creation and citizen appointment booking. */
@Service
@Transactional
public class AppointmentWorkflow {
	private static final Duration MAXIMUM_SLOT_DURATION = Duration.ofHours(24);
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AssignmentLifecycleDirectory assignments;
	private final CitizenAccess citizens;
	private final AppointmentDirectory appointments;

	/** @param access provider-owner authorization
	 * @param providers provider lifecycle checks
	 * @param catalog service ownership and revision checks
	 * @param assignments Village assignment validation
	 * @param citizens citizen booking eligibility
	 * @param appointments appointment persistence
	 */
	public AppointmentWorkflow(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			AssignmentLifecycleDirectory assignments, CitizenAccess citizens, AppointmentDirectory appointments) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.assignments = assignments;
		this.citizens = citizens;
		this.appointments = appointments;
	}

	/** @param actor authenticated provider owner
	 * @param provider route provider UUID
	 * @param service route service UUID
	 * @param assignment route Village assignment UUID
	 * @param startsAt inclusive slot start
	 * @param endsAt exclusive slot end
	 * @param correlationId request audit reference
	 * @return created availability or a safe failure
	 */
	public Result<Slot> createSlot(UUID actor, UUID provider, UUID service, UUID assignment, Instant startsAt, Instant endsAt,
			String correlationId) {
		if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)
				|| Duration.between(startsAt, endsAt).compareTo(MAXIMUM_SLOT_DURATION) > 0) {
			return failure(Outcome.INVALID_SLOT_TIME);
		}
		if (!access.lockOwnerGrant(actor, provider, WritePermission.APPOINTMENT_SLOT_CREATE) || !providers.lockActive(provider)) {
			return failure(Outcome.PROVIDER_NOT_FOUND);
		}
		if (!catalog.lockService(provider, service)) {
			return failure(Outcome.SERVICE_NOT_FOUND);
		}
		var coverage = assignments.find(Level.VILLAGE, service, assignment);
		if (coverage == null || coverage.status() != Status.ACTIVE || !coverage.ancestorsActive()
				|| !catalog.lockApprovedRevision(service, coverage.revisionId())) {
			return failure(Outcome.ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED);
		}
		Slot created = appointments.create(assignment, startsAt, endsAt, actor, correlationId);
		return created == null ? failure(Outcome.SLOT_TIME_CONFLICT) : new Result<>(Outcome.OK, created);
	}

	/** @param actor authenticated citizen
	 * @param village selected Village route
	 * @param assignment public service assignment route
	 * @param limit requested page size
	 * @param offset available records to skip
	 * @return available slots or a current eligibility failure
	 */
	public Result<CitizenAccess.Page<Slot>> available(UUID actor, UUID village, UUID assignment, int limit, int offset) {
		var eligibility = citizens.eligibility(actor, village, assignment);
		if (eligibility.outcome() != CitizenAccess.Outcome.OK) {
			return eligibility.outcome() == CitizenAccess.Outcome.FORBIDDEN ? failure(Outcome.FORBIDDEN)
					: failure(Outcome.VILLAGE_SERVICE_NOT_FOUND);
		}
		if (!eligibility.body().eligible()) {
			return failure(Outcome.NOT_ELIGIBLE);
		}
		List<Slot> slots = appointments.available(assignment, limit + 1, offset);
		return new Result<>(Outcome.OK, page(slots, limit, offset));
	}

	/** @param actor authenticated citizen
	 * @param village selected Village route
	 * @param assignment public service assignment route
	 * @param slot requested slot UUID
	 * @param correlationId request audit reference
	 * @return exclusive booking or a safe conflict
	 */
	public Result<Booking> book(UUID actor, UUID village, UUID assignment, UUID slot, String correlationId) {
		var eligibility = citizens.eligibility(actor, village, assignment);
		if (eligibility.outcome() != CitizenAccess.Outcome.OK) {
			return eligibility.outcome() == CitizenAccess.Outcome.FORBIDDEN ? failure(Outcome.FORBIDDEN)
					: failure(Outcome.VILLAGE_SERVICE_NOT_FOUND);
		}
		if (!eligibility.body().eligible()) {
			return failure(Outcome.NOT_ELIGIBLE);
		}
		var booking = appointments.book(actor, village, assignment, slot, correlationId);
		return switch (booking.outcome()) {
			case OK -> new Result<>(Outcome.OK, booking.booking());
			case SLOT_NOT_FOUND -> failure(Outcome.SLOT_NOT_FOUND);
			case SLOT_ALREADY_BOOKED -> failure(Outcome.SLOT_ALREADY_BOOKED);
		};
	}

	/** @param <T> item type
	 * @param rows bounded result with optional lookahead
	 * @param limit requested size
	 * @param offset requested offset
	 * @return immutable page
	 */
	private <T> CitizenAccess.Page<T> page(List<T> rows, int limit, int offset) {
		return new CitizenAccess.Page<>(List.copyOf(rows.subList(0, Math.min(rows.size(), limit))), limit, offset,
				rows.size() > limit);
	}

	/** @param <T> body type
	 * @param outcome failure outcome
	 * @return failure without a body
	 */
	private <T> Result<T> failure(Outcome outcome) {
		return new Result<>(outcome, null);
	}

	/** Stable appointment workflow outcomes. */
	public enum Outcome {
		OK, INVALID_SLOT_TIME, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, ACTIVE_VILLAGE_ASSIGNMENT_REQUIRED,
		SLOT_TIME_CONFLICT, FORBIDDEN, VILLAGE_SERVICE_NOT_FOUND, NOT_ELIGIBLE, SLOT_NOT_FOUND, SLOT_ALREADY_BOOKED
	}

	/** @param <T> response body type
	 * @param outcome operation outcome
	 * @param body success body
	 */
	public record Result<T>(Outcome outcome, T body) {}
}
