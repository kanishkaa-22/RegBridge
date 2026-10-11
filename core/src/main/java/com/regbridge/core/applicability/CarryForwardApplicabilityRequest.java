package com.regbridge.core.applicability;

/**
 * Body of POST /api/applicability/{id}/carry-forward: the reason is required (at most 2000 characters)
 * and written for the new wording; the old reason is not copied.
 */
public record CarryForwardApplicabilityRequest(String reason) {
}
