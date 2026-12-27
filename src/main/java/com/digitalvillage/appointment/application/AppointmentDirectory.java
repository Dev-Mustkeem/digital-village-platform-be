package com.digitalvillage.appointment.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns appointment slot availability and exclusive citizen bookings. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class AppointmentDirectory {
	private final JdbcTemplate jdbc;

	/** @param jdbc appointment persistence */
	public AppointmentDirectory(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** @param assignment eligible Village assignment
	 * @param startsAt inclusive slot start
	 * @param endsAt exclusive slot end
	 * @param actor provider owner creating availability
	 * @param correlationId request audit reference
	 * @return created slot, or null when the interval is not future or duplicates an existing slot
	 */
	public Slot create(UUID assignment, Instant startsAt, Instant endsAt, UUID actor, String correlationId) {
		UUID id = UUID.randomUUID();
		OffsetDateTime starts = startsAt.atOffset(ZoneOffset.UTC);
		OffsetDateTime ends = endsAt.atOffset(ZoneOffset.UTC);
		return jdbc.query("""
				INSERT INTO appointment_slot
				    (id, village_assignment_id, starts_at, ends_at, created_by, correlation_id)
				SELECT ?, ?, ?, ?, ?, ? WHERE ? > statement_timestamp()
				ON CONFLICT (village_assignment_id, starts_at, ends_at) DO NOTHING
				RETURNING id, village_assignment_id, starts_at, ends_at
				""", rows -> rows.next() ? slot(rows) : null, id, assignment, starts, ends, actor, correlationId, starts);
	}

	/** @param assignment visible Village assignment
	 * @param maximum maximum records to return, including lookahead
	 * @param offset available records to skip
	 * @return future slots without a booking, ordered chronologically
	 */
	public List<Slot> available(UUID assignment, int maximum, int offset) {
		return jdbc.query("""
				SELECT s.id, s.village_assignment_id, s.starts_at, s.ends_at
				FROM appointment_slot s
				WHERE s.village_assignment_id = ? AND s.starts_at > statement_timestamp()
				  AND NOT EXISTS (SELECT 1 FROM appointment_booking b WHERE b.slot_id = s.id)
				ORDER BY s.starts_at, s.id LIMIT ? OFFSET ?
				""", (rows, index) -> slot(rows), assignment, maximum, offset);
	}

	/** @param citizen eligible citizen account
	 * @param village route Village UUID
	 * @param assignment route Village assignment UUID
	 * @param slot requested future slot
	 * @param correlationId request audit reference
	 * @return booking result, distinguishing a missing slot from an already claimed slot
	 */
	public BookingResult book(UUID citizen, UUID village, UUID assignment, UUID slot, String correlationId) {
		Slot locked = jdbc.query("""
				SELECT s.id, s.village_assignment_id, s.starts_at, s.ends_at
				FROM appointment_slot s
				JOIN village_service_assignment a ON a.id = s.village_assignment_id
				WHERE s.id = ? AND s.village_assignment_id = ? AND a.village_id = ?
				  AND s.starts_at > statement_timestamp()
				FOR UPDATE OF s
				""", rows -> rows.next() ? slot(rows) : null, slot, assignment, village);
		if (locked == null) {
			return new BookingResult(BookingOutcome.SLOT_NOT_FOUND, null);
		}
		UUID id = UUID.randomUUID();
		int inserted = jdbc.update("""
				INSERT INTO appointment_booking (id, slot_id, citizen_account_id, correlation_id)
				VALUES (?, ?, ?, ?) ON CONFLICT (slot_id) DO NOTHING
				""", id, slot, citizen, correlationId);
		return inserted == 0 ? new BookingResult(BookingOutcome.SLOT_ALREADY_BOOKED, null)
				: new BookingResult(BookingOutcome.OK,
						new Booking(id, locked.id(), assignment, village, locked.startsAt(), locked.endsAt(), "BOOKED"));
	}

	/** @param rows slot projection
	 * @return mapped slot
	 * @throws SQLException when a projected column cannot be read
	 */
	private Slot slot(ResultSet rows) throws SQLException {
		return new Slot(rows.getObject("id", UUID.class), rows.getObject("village_assignment_id", UUID.class),
				rows.getObject("starts_at", OffsetDateTime.class).toInstant(),
				rows.getObject("ends_at", OffsetDateTime.class).toInstant());
	}

	/** Booking persistence outcomes. */
	public enum BookingOutcome { OK, SLOT_NOT_FOUND, SLOT_ALREADY_BOOKED }

	/** @param id stable slot UUID
	 * @param assignmentId owning Village assignment
	 * @param startsAt inclusive start timestamp
	 * @param endsAt exclusive end timestamp
	 */
	public record Slot(UUID id, UUID assignmentId, Instant startsAt, Instant endsAt) {}

	/** @param id stable appointment UUID
	 * @param slotId reserved slot UUID
	 * @param assignmentId booked Village assignment
	 * @param villageId booked Village
	 * @param startsAt inclusive start timestamp
	 * @param endsAt exclusive end timestamp
	 * @param status current appointment status
	 */
	public record Booking(UUID id, UUID slotId, UUID assignmentId, UUID villageId, Instant startsAt, Instant endsAt,
			String status) {}

	/** @param outcome persistence outcome
	 * @param booking created booking on success
	 */
	public record BookingResult(BookingOutcome outcome, Booking booking) {}
}
