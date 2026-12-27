package com.digitalvillage.operations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.digitalvillage.geography.application.AdministratorDelegationTargets;
import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.ScopedAssignment;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Assignment;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Level;
import com.digitalvillage.serviceassignment.application.AssignmentLifecycleDirectory.Status;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates scoped assignment suspension and reactivation in a single transaction. */
@Service
public class ServiceAssignmentLifecycle {
	private final ProviderAccess access;
	private final AdministratorDelegationTargets geography;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final AssignmentLifecycleDirectory assignments;

	/** @param access live administrative grants
	 * @param geography geography ancestry and activity checks
	 * @param providers provider lifecycle checks
	 * @param catalog service ownership and revision checks
	 * @param assignments assignment lifecycle persistence
	 */
	public ServiceAssignmentLifecycle(ProviderAccess access, AdministratorDelegationTargets geography,
			ProviderDirectory providers, CatalogDirectory catalog, AssignmentLifecycleDirectory assignments) {
		this.access = access;
		this.geography = geography;
		this.providers = providers;
		this.catalog = catalog;
		this.assignments = assignments;
	}

	/** @param selection authenticated actor and assignment identified by the route
	 * @param next requested status to preview
	 * @return affected assignment IDs or a safe failure outcome
	 */
	@Transactional
	public Result preview(Selection selection, Status next) {
		return process(selection, next, null, null, null);
	}

	/** @param selection authenticated actor and assignment identified by the route
	 * @param next requested resulting status
	 * @param reason validated audit reason
	 * @param correlationId request audit reference
	 * @param ifMatch strong entity tag from the matching preview, or null when omitted
	 * @return updated assignment receipt or a safe failure outcome
	 */
	@Transactional
	public Result change(Selection selection, Status next, String reason, String correlationId, String ifMatch) {
		return process(selection, next, reason, correlationId, ifMatch);
	}

	/** @param selection authenticated actor and route identifiers
	 * @param next requested resulting status
	 * @param reason audit justification, null for a preview
	 * @param correlationId request audit reference
	 * @param ifMatch preview entity tag supplied with a status change
	 * @return preview, committed change, or safe failure outcome
	 */
	private Result process(Selection selection, Status next, String reason, String correlationId, String ifMatch) {
		UUID actor = selection.actor();
		Level level = selection.level();
		List<UUID> scopes = switch (level) {
			case STATE -> List.of();
			case DISTRICT -> access.lockAssignmentGrants(actor, ScopedAssignment.DISTRICT);
			case TALUKA -> access.lockAssignmentGrants(actor, ScopedAssignment.TALUKA);
			case VILLAGE -> access.lockAssignmentGrants(actor, ScopedAssignment.VILLAGE);
		};
		if (level == Level.STATE ? !access.lockGlobalGrant(actor, WritePermission.SERVICE_ASSIGN_STATE) : scopes.isEmpty()) {
			return new Result(Outcome.FORBIDDEN, null, null);
		}
		Assignment assignment = assignments.find(level, selection.service(), selection.id());
		if (assignment == null || (level != Level.STATE && !scopes.contains(assignment.scopeId()))
				|| !catalog.lockService(selection.provider(), selection.service())) {
			return new Result(Outcome.NOT_FOUND, null, null);
		}
		if (!assignments.lockRoot(assignment.rootId())) {
			return new Result(Outcome.NOT_FOUND, null, null);
		}
		assignment = assignments.find(level, selection.service(), selection.id());
		if (assignment == null) {
			return new Result(Outcome.NOT_FOUND, null, null);
		}
		var descendants = assignments.descendantsToChange(assignment, next);
		boolean selectedChanges = assignment.status() != next;
		if (!selectedChanges && descendants.isEmpty()) {
			return new Result(Outcome.STATUS_CONFLICT, null, null);
		}
		if (next == Status.ACTIVE && !assignment.ancestorsActive()) {
			return new Result(Outcome.ACTIVE_PARENT_REQUIRED, null, null);
		}
		if (next == Status.ACTIVE && (!providers.lockActive(selection.provider())
				|| !catalog.lockApprovedRevision(selection.service(), assignment.revisionId())
				|| !lockActiveGeography(assignment) || !descendants.stream().allMatch(this::lockActiveGeography))) {
			return new Result(Outcome.REACTIVATION_PREREQUISITES, null, null);
		}
		var descendantIds = descendants.stream().map(Assignment::id).sorted().toList();
		String eTag = previewTag(selection, next, selectedChanges, descendantIds);
		if (reason == null) {
			return new Result(Outcome.OK, null, new Preview(next, selectedChanges, descendantIds, eTag));
		}
		if (ifMatch == null && !descendantIds.isEmpty()) {
			return new Result(Outcome.CASCADE_CONFIRMATION_REQUIRED, null, null);
		}
		if (ifMatch != null && !eTag.equals(ifMatch.trim())) {
			return new Result(Outcome.CASCADE_PREVIEW_CHANGED, null, null);
		}
		int version = apply(assignment, descendants, selectedChanges, next, actor, reason, correlationId);
		return new Result(Outcome.OK, new Receipt(assignment.id(), assignment.serviceId(), assignment.revisionId(),
				assignment.targetId(), next, version, descendants.size()), null);
	}

	/** @param selection selected assignment and route context
	 * @param next status that was previewed
	 * @param selectedChanges whether the selected assignment will change
	 * @param descendantIds sorted UUIDs of descendants that will change
	 * @return quoted strong entity tag for the current set of changes
	 * @throws IllegalStateException if the Java runtime does not provide SHA-256
	 */
	private String previewTag(Selection selection, Status next, boolean selectedChanges, List<UUID> descendantIds) {
		String plan = selection.provider() + ":" + selection.service() + ":" + selection.level() + ":"
				+ selection.id() + ":" + next + ":" + selectedChanges + ":" + descendantIds;
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(plan.getBytes(StandardCharsets.UTF_8));
			return "\"" + HexFormat.of().formatHex(digest) + "\"";
		}
		catch (NoSuchAlgorithmException unavailable) {
			throw new IllegalStateException("SHA-256 is unavailable", unavailable);
		}
	}

	/** @param assignment selected assignment held stable by the State root lock
	 * @param descendants affected descendants in parent-first order
	 * @param selectedChanges whether the selected row needs a status change
	 * @param next requested resulting status
	 * @param actor authenticated executor for every affected row
	 * @param reason audit justification
	 * @param correlationId request audit reference
	 * @return selected assignment's current transition version
	 */
	private int apply(Assignment assignment, List<Assignment> descendants, boolean selectedChanges, Status next,
			UUID actor, String reason, String correlationId) {
		if (next == Status.SUSPENDED) {
			for (Assignment descendant : descendants.reversed()) {
				assignments.change(descendant, next, actor, reason, correlationId);
			}
		}
		int version = selectedChanges ? assignments.change(assignment, next, actor, reason, correlationId)
				: assignments.currentVersion(assignment);
		if (next == Status.ACTIVE) {
			for (Assignment descendant : descendants) {
				assignments.change(descendant, next, actor, reason, correlationId);
			}
		}
		return version;
	}

	/** @param assignment scoped assignment to reactivate
	 * @return whether the entire geography path is active and locked
	 */
	private boolean lockActiveGeography(Assignment assignment) {
		UUID target = assignment.targetId();
		return switch (assignment.level()) {
			case STATE -> Boolean.TRUE.equals(geography.lockStateActivity(target));
			case DISTRICT -> geography.lockActiveDistrictParent(target, List.of(assignment.scopeId())) != null;
			case TALUKA -> geography.lockActiveTalukaParent(target, List.of(assignment.scopeId())) != null;
			case VILLAGE -> geography.lockActiveVillageParent(target, List.of(assignment.scopeId())) != null;
		};
	}

	/** Assignment status change outcomes. */
	public enum Outcome {
		OK, FORBIDDEN, NOT_FOUND, STATUS_CONFLICT, ACTIVE_PARENT_REQUIRED, CASCADE_CONFIRMATION_REQUIRED,
		CASCADE_PREVIEW_CHANGED, REACTIVATION_PREREQUISITES
	}

	/** @param actor authenticated executor
	 * @param provider owning provider UUID
	 * @param service assigned service UUID
	 * @param level selected assignment level
	 * @param id selected assignment UUID
	 */
	public record Selection(UUID actor, UUID provider, UUID service, Level level, UUID id) {}

	/** @param outcome status change outcome
	 * @param receipt updated assignment on success
	 * @param preview prospective changes on a successful preview
	 */
	public record Result(Outcome outcome, Receipt receipt, Preview preview) {}

	/** @param status requested resulting status
	 * @param selectedChanges whether the selected assignment itself will change
	 * @param descendantIds exact descendants that will change
	 * @param eTag strong validator sent in the response headers
	 */
	public record Preview(Status status, boolean selectedChanges, List<UUID> descendantIds, @JsonIgnore String eTag) {}

	/** @param id assignment UUID
	 * @param serviceId assigned service UUID
	 * @param revisionId unchanged approved revision UUID
	 * @param targetId assigned geography UUID
	 * @param status resulting status
	 * @param transitionVersion audit sequence for this assignment
	 * @param updatedDescendantCount number of descendants updated
	 */
	public record Receipt(UUID id, UUID serviceId, UUID revisionId, UUID targetId, Status status, int transitionVersion,
			int updatedDescendantCount) {}
}
