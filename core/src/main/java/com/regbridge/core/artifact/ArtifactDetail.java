package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.regbridge.core.mapping.MappingQueueItem;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/artifacts/{id}: the artifact with its body and attributes, every version of the
 * same artifact code (oldest first, this one included) and the mappings pointing to it.
 *
 * @param attributes the jsonb column passed through as raw JSON: it appears in the API as a real
 *                   JSON object, and INR amounts / rates are never converted to floating point
 */
public record ArtifactDetail(
		UUID id,
		UUID productId,
		String productCode,
		String productName,
		ArtifactType type,
		String code,
		int version,
		String title,
		String body,
		@Schema(type = "object", description = "raw JSON object, as stored") @JsonRawValue String attributes,
		String storagePath,
		LocalDate effectiveDate,
		LocalDate expirationDate,
		boolean synthetic,
		List<Version> versions,
		List<MappingQueueItem> mappings) {

	/** One version of the same (product, type, code). */
	@Schema(name = "ArtifactDetailVersion")
	public record Version(UUID id, int version, String title, LocalDate effectiveDate, LocalDate expirationDate,
			boolean synthetic) {
	}
}
