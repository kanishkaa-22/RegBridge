package com.regbridge.core.suggestion;

/**
 * Why a suggestion was not created, in the order the checks run (the first that applies is reported).
 * A skip never fails the run: the AI may re-run, and the data may have changed since it looked.
 */
public enum SkipReason {
	/** The same requirement + artifact appeared earlier in this request. */
	duplicate_in_batch,
	requirement_not_found,
	artifact_not_found,
	/** Requirement, artifact and service account are not all synthetic or all real. */
	synthetic_real_mix,
	/** The requirement's wording has been replaced; currentVersionId names the current one (if any). */
	requirement_superseded,
	/** The artifact version has expired (Indian date); newestVersionId names the newest non-expired one (if any). */
	artifact_expired,
	/** A reviewer confirmed that the requirement doesn't apply to the artifact's product. */
	not_applicable,
	/** The pair already has a mapping, in any status. */
	pair_exists
}
