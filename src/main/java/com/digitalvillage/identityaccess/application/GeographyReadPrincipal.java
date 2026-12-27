package com.digitalvillage.identityaccess.application;

import java.util.List;
import java.util.UUID;

/**
 * Carries the account and scope grants that independently supply geography.read.
 *
 * @param accountId authenticated account
 * @param scopes effective geography read scopes
 */
public record GeographyReadPrincipal(UUID accountId, List<Scope> scopes) {

	/**
	 * Identifies the root of a granted geography branch.
	 *
	 * @param kind level of the scope
	 * @param anchorId geographical anchor, null for global access
	 */
	public record Scope(Kind kind, UUID anchorId) {}

	/** Lists the supported geographic scope levels. */
	public enum Kind { GLOBAL, STATE, DISTRICT, TALUKA, VILLAGE }
}
