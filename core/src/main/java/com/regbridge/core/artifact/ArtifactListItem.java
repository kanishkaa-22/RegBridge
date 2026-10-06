package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of GET /api/artifacts (built directly by a JPQL constructor projection).
 * Body and attributes are only in the detail.
 */
public record ArtifactListItem(
		UUID id,
		UUID productId,
		String productCode,
		ArtifactType type,
		String code,
		int version,
		String title,
		LocalDate effectiveDate,
		LocalDate expirationDate,
		boolean synthetic) {
}
