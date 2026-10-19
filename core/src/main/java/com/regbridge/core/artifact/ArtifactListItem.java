package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One row of GET /api/artifacts (built directly by a JPQL constructor projection).
 * Body and attributes only with ?includeBody=true (for the AI service); otherwise they are left out of the JSON.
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
		boolean synthetic,
		@JsonInclude(JsonInclude.Include.NON_NULL) String body,
		@JsonInclude(JsonInclude.Include.NON_NULL) @Schema(type = "object", description = "raw JSON object, as stored") @JsonRawValue String attributes) {

	/** Without body and attributes (the default list). */
	public ArtifactListItem(UUID id, UUID productId, String productCode, ArtifactType type, String code, int version,
			String title, LocalDate effectiveDate, LocalDate expirationDate, boolean synthetic) {
		this(id, productId, productCode, type, code, version, title, effectiveDate, expirationDate, synthetic, null, null);
	}
}
