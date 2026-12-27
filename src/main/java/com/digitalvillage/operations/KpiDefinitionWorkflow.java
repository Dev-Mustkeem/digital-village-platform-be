package com.digitalvillage.operations;

import java.time.Instant;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.ProviderAccess;
import com.digitalvillage.identityaccess.application.ProviderAccess.WritePermission;
import com.digitalvillage.kpi.application.KpiDefinitions;
import com.digitalvillage.kpi.application.KpiDefinitions.Definition;
import com.digitalvillage.kpi.application.KpiDefinitions.Page;
import com.digitalvillage.kpi.application.KpiDefinitions.Version;
import com.digitalvillage.kpi.application.KpiSchema;
import com.digitalvillage.provider.application.ProviderDirectory;
import com.digitalvillage.servicecatalog.application.CatalogDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Provider ownership, Catalog eligibility and the KPI version workflow. */
@Service
@Transactional
public class KpiDefinitionWorkflow {
	private final ProviderAccess access;
	private final ProviderDirectory providers;
	private final CatalogDirectory catalog;
	private final KpiDefinitions definitions;

	/** @param access Identity permission contracts
	 * @param providers active Provider contract
	 * @param catalog Catalog ownership and approval contracts
	 * @param definitions KPI registry and workflow persistence
	 */
	public KpiDefinitionWorkflow(ProviderAccess access, ProviderDirectory providers, CatalogDirectory catalog,
			KpiDefinitions definitions) {
		this.access = access;
		this.providers = providers;
		this.catalog = catalog;
		this.definitions = definitions;
	}

	/** @param target authenticated actor and service target
	 * @param code requested stable service-local code
	 * @param schema requested first version content
	 * @param correlationId request audit reference
	 * @return initial draft or a safe failure
	 */
	public Result<Version> create(Target target, String code, KpiSchema schema, String correlationId) {
		Outcome eligibility = authorize(target, Access.OWNER);
		if (eligibility != Outcome.OK) {
			return new Result<>(eligibility, null);
		}
		String normalizedCode = KpiSchema.normalizeCode(code);
		KpiSchema content = schema == null || normalizedCode == null ? null : schema.normalized(normalizedCode);
		if (content == null) {
			return new Result<>(Outcome.INVALID_SCHEMA, null);
		}
		Definition definition = definitions.create(target.service(), normalizedCode);
		return definition == null ? new Result<>(Outcome.CODE_CONFLICT, null)
				: new Result<>(Outcome.OK, definitions.draft(definition, content, target.actor(), correlationId));
	}

	/** @param target authenticated actor and service target
	 * @param id stable definition UUID
	 * @param schema requested version content
	 * @param correlationId request audit reference
	 * @return appended draft or safe failure
	 */
	public Result<Version> append(Target target, UUID id, KpiSchema schema, String correlationId) {
		Outcome eligibility = authorize(target, Access.OWNER);
		if (eligibility != Outcome.OK) {
			return new Result<>(eligibility, null);
		}
		Definition definition = definitions.find(target.service(), id, true);
		if (definition == null) {
			return new Result<>(Outcome.DEFINITION_NOT_FOUND, null);
		}
		KpiSchema content = schema == null ? null : schema.normalized(definition.code());
		return content == null ? new Result<>(Outcome.INVALID_SCHEMA, null)
				: new Result<>(Outcome.OK, definitions.draft(definition, content, target.actor(), correlationId));
	}

	/** @param target authenticated actor and service target
	 * @param id stable definition UUID
	 * @param version requested version number
	 * @param approval whether this action is approval
	 * @param effectiveFrom optional effective time for an approval
	 * @param correlationId request audit reference
	 * @return updated version or a safe workflow failure
	 */
	public Result<Version> transition(Target target, UUID id, int version, boolean approval, Instant effectiveFrom,
			String correlationId) {
		Outcome eligibility = authorize(target, approval ? Access.APPROVER : Access.OWNER);
		if (eligibility != Outcome.OK) {
			return new Result<>(eligibility, null);
		}
		if (approval) {
			var revision = catalog.lockCurrentRevision(target.provider(), target.service());
			if (revision == null || revision.status() != CatalogDirectory.Status.APPROVED) {
				return new Result<>(Outcome.SERVICE_APPROVAL_REQUIRED, null);
			}
		}
		Definition definition = definitions.find(target.service(), id, true);
		if (definition == null) {
			return new Result<>(Outcome.DEFINITION_NOT_FOUND, null);
		}
		var transition = definitions.transition(definition, version, approval, effectiveFrom, target.actor(), correlationId);
		Outcome outcome = switch (transition.outcome()) {
			case OK -> Outcome.OK;
			case NOT_FOUND -> Outcome.VERSION_NOT_FOUND;
			case STATE_CONFLICT -> Outcome.STATE_CONFLICT;
			case EFFECTIVE_CONFLICT -> Outcome.EFFECTIVE_CONFLICT;
			case RATIO_INPUTS_REQUIRED -> Outcome.RATIO_INPUTS_REQUIRED;
		};
		return new Result<>(outcome, transition.version());
	}

	/** @param target authenticated actor and service target
	 * @param limit requested page size
	 * @param offset number of entries to skip
	 * @return scoped definition page or safe failure
	 */
	public Result<Page<Definition>> list(Target target, int limit, int offset) {
		Outcome eligibility = authorize(target, Access.READER);
		return eligibility == Outcome.OK ? new Result<>(Outcome.OK, definitions.list(target.service(), limit, offset))
				: new Result<>(eligibility, null);
	}

	/** @param target authenticated actor and service target
	 * @param id requested definition UUID
	 * @param limit requested page size
	 * @param offset number of entries to skip
	 * @return scoped version history or safe failure
	 */
	public Result<Page<Version>> versions(Target target, UUID id, int limit, int offset) {
		Outcome eligibility = authorize(target, Access.READER);
		if (eligibility != Outcome.OK) {
			return new Result<>(eligibility, null);
		}
		Definition definition = definitions.find(target.service(), id, false);
		return definition == null ? new Result<>(Outcome.DEFINITION_NOT_FOUND, null)
				: new Result<>(Outcome.OK, definitions.versions(definition, limit, offset));
	}

	/** @param target authenticated actor and service target
	 * @param operation required access mode
	 * @return whether the caller may operate on this active provider's service
	 */
	private Outcome authorize(Target target, Access operation) {
		boolean allowed = switch (operation) {
			case OWNER -> access.lockOwnerGrant(target.actor(), target.provider(), WritePermission.KPI_DEFINITION_WRITE);
			case APPROVER -> access.lockGlobalGrant(target.actor(), WritePermission.KPI_DEFINITION_APPROVE);
			case READER -> access.lockOwnerGrant(target.actor(), target.provider(), WritePermission.KPI_DEFINITION_READ)
					|| access.lockGlobalGrant(target.actor(), WritePermission.KPI_DEFINITION_READ);
		};
		if (operation == Access.APPROVER && !allowed) {
			return Outcome.FORBIDDEN;
		}
		if (!allowed || !providers.lockActive(target.provider())) {
			return Outcome.PROVIDER_NOT_FOUND;
		}
		return catalog.lockService(target.provider(), target.service()) ? Outcome.OK : Outcome.SERVICE_NOT_FOUND;
	}

	/** Required permissions for workflow operations. */
	private enum Access { OWNER, APPROVER, READER }

	/** KPI workflow business outcomes. */
	public enum Outcome {
		OK, FORBIDDEN, PROVIDER_NOT_FOUND, SERVICE_NOT_FOUND, DEFINITION_NOT_FOUND, VERSION_NOT_FOUND, INVALID_SCHEMA,
		CODE_CONFLICT, STATE_CONFLICT, EFFECTIVE_CONFLICT, SERVICE_APPROVAL_REQUIRED, RATIO_INPUTS_REQUIRED
	}

	/** @param actor authenticated actor UUID
	 * @param provider owning provider UUID
	 * @param service target service UUID
	 */
	public record Target(UUID actor, UUID provider, UUID service) {}

	/** @param <T> response payload type
	 * @param outcome workflow outcome
	 * @param payload response projection on success
	 */
	public record Result<T>(Outcome outcome, T payload) {}
}
