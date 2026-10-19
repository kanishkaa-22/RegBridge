package com.regbridge.core.imports;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A stored regulation document (metadata only; the bytes are GET /api/documents/{id}/content).
 *
 * @param batches the import batches that use this document, oldest first
 */
public record DocumentItem(
		UUID id,
		String sha256,
		long sizeBytes,
		String contentType,
		String fileName,
		String sourceUrl,
		Instant retrievedAt,
		Person uploadedBy,
		Instant createdAt,
		List<BatchRef> batches,
		boolean synthetic) {

	@Schema(name = "DocumentItemPerson")
	public record Person(UUID id, String name) {
	}

	public record BatchRef(UUID id, ImportStatus status) {
	}
}
