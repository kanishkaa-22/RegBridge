package com.regbridge.core.imports;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Where regulation documents are kept. Today: the database (DatabaseDocumentStore, table source_document);
 * an object store could replace it later without changing the services.
 */
public interface DocumentStore {

	/** A document to store; sha256 is the hex SHA-256 of content (the database checks it again). */
	record NewDocument(byte[] content, String sha256, String contentType, String fileName, String sourceUrl,
			Instant retrievedAt, UUID uploadedBy, boolean synthetic) {
	}

	/** Stores the document; empty if a document with the same hash already exists (nothing stored). */
	Optional<UUID> store(NewDocument document);

	Optional<UUID> findIdBySha256(String sha256);

	/** Metadata and the batches using it, 1 statement. */
	Optional<DocumentItem> find(UUID id);

	/** The stored bytes with their type and name, 1 statement. */
	Optional<Content> content(UUID id);

	record Content(byte[] bytes, String contentType, String fileName) {
	}
}
