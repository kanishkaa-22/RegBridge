package com.regbridge.core.impact;

/** What exists on the new version: nothing, a pending proposal, or a decision (change_impacts, V6). */
public enum ImpactProgress {
	none, pending, approved, rejected, not_applicable
}
