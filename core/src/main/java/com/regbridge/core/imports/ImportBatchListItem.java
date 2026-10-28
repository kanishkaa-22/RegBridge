package com.regbridge.core.imports;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of GET /api/imports. citation: the regulation's, or the new one's while pending. origin: manual (a reviewer
 * entered it) or ai_suggested (the AI service proposed it from the document's text).
 */
public record ImportBatchListItem(
		UUID id,
		ImportStatus status,
		String kind,
		String origin,
		UUID regulationId,
		String citation,
		UUID documentId,
		String documentSha256,
		String createdByName,
		Instant createdAt,
		String reviewerName,
		Instant reviewedAt,
		ImportBatchDetail.Counts counts,
		boolean synthetic) {
}
