package com.regbridge.core.mapping;

import java.util.UUID;

/**
 * Body of POST /api/mappings. requirementId and artifactId are required; note is optional
 * (the creator's note, at most 2000 characters). ManualMappingService checks all of it.
 */
public record CreateMappingRequest(UUID requirementId, UUID artifactId, String note) {
}
