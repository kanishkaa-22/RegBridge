package com.regbridge.core.applicability;

/** What an applicability record says (native enum applicability_kind, V5). */
public enum ApplicabilityKind {
	/** The requirement does not apply to the product. */
	not_applicable,
	/** Withdraws a confirmed not_applicable decision (supersedes it once confirmed). */
	withdrawal
}
