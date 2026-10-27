package com.regbridge.core.imports;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where regulation documents are kept. Today: the database (DatabaseDocumentStore, table source_document);
 * an object store could replace it later without changing the services.
 */
public interface DocumentStore {

	/**
	 * A document to store; sha256 is the hex SHA-256 of content (the database checks it again). textExtraction and
	 * pageCount: what extracting its text gave (DocumentText), stored with it once.
	 */
	record NewDocument(byte[] content, String sha256, String contentType, String fileName, String sourceUrl,
			Instant retrievedAt, UUID uploadedBy, boolean synthetic, DocumentText.Status textExtraction,
			Integer pageCount) {
	}

	/** Stores the document; empty if a document with the same hash already exists (nothing stored). */
	Optional<UUID> store(NewDocument document);

	/** Stores the extracted pages of a document just stored (document_page, V11), in one batch. */
	void storePages(UUID documentId, List<DocumentText.Page> pages);

	Optional<UUID> findIdBySha256(String sha256);

	/** Metadata and the batches using it, 1 statement. */
	Optional<DocumentItem> find(UUID id);

	/** Whether a document with this id is stored, 1 statement. */
	boolean exists(UUID id);

	/** One page of the document's extracted pages (V11), optionally within from..to, 1 or 2 statements. */
	org.springframework.data.domain.Page<DocumentPageItem> pages(UUID id, Integer from, Integer to,
			com.regbridge.core.common.web.SortOptions.Resolved sort, org.springframework.data.domain.Pageable pageable);

	/** The stored bytes with their type and name, 1 statement. */
	Optional<Content> content(UUID id);

	record Content(byte[] bytes, String contentType, String fileName) {
	}
}
