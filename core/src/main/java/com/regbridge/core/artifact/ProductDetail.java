package com.regbridge.core.artifact;

import java.util.Map;
import java.util.UUID;

/**
 * GET /api/products/{id}: the product, how many of its policies are in force, and how many
 * artifact rows (all versions) it has per type. Every type is listed, 0 included.
 */
public record ProductDetail(
		UUID id,
		String code,
		String name,
		String lineOfBusiness,
		String jurisdiction,
		long inForcePolicyCount,
		Map<ArtifactType, Long> artifactCounts,
		boolean synthetic) {
}
