package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.UUID;

/** Flat result of the artifact detail query (artifact + product in one statement). */
public record ArtifactDetailRow(
		UUID id,
		UUID productId,
		String productCode,
		String productName,
		ArtifactType type,
		String code,
		int version,
		String title,
		String body,
		String attributes,
		String storagePath,
		LocalDate effectiveDate,
		LocalDate expirationDate,
		boolean synthetic) {
}
