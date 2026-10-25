package com.regbridge.core.imports;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A stored regulation document (metadata only; the bytes are GET /api/documents/{id}/content).
 *
 * @param textExtraction what extracting its text gave at upload; null for documents stored before that existed
 * @param pageCount its pages (PDF), 1 for plain text; null when unknown (HTML, unreadable, stored before V11)
 * @param textLayerPages pages whose text is the document's own (born-digital)
 * @param ocrPages pages whose text is an OCR layer over a scanned image (may contain recognition errors)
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
		DocumentText.Status textExtraction,
		Integer pageCount,
		int textLayerPages,
		int ocrPages,
		List<BatchRef> batches,
		boolean synthetic) {

	@Schema(name = "DocumentItemPerson")
	public record Person(UUID id, String name) {
	}

	public record BatchRef(UUID id, ImportStatus status) {
	}
}
