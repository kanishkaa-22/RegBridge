package com.regbridge.core.applicability;

/**
 * Body of POST /api/applicability/{id}/confirm and /reject. The comment is optional for confirm and
 * required for reject; ApplicabilityService checks both (one place for the rules).
 */
public record ReviewApplicabilityRequest(String comment) {
}
