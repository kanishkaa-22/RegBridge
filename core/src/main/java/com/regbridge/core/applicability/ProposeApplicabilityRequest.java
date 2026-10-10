package com.regbridge.core.applicability;

import java.util.UUID;

/**
 * Body of POST /api/applicability: requirementId and productId are required, and so is the reason
 * (why the requirement doesn't apply, at most 2000 characters). ApplicabilityService checks all of it.
 */
public record ProposeApplicabilityRequest(UUID requirementId, UUID productId, String reason) {
}
