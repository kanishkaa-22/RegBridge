package com.regbridge.core.imports;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Uploading and reading regulation documents. Storing a document changes nothing else: requirements are only
 * written when an import batch is confirmed. Every rule is checked here first; the V7 CHECKs and triggers
 * (hash, size, type, data kind, immutability) are the safety net.
 */
@Service
public class DocumentService {

	/** The database's own limit (V7 CHECK source_document_size). */
	static final long DATABASE_MAX_BYTES = 20L * 1024 * 1024;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	/** One upload: the bytes and what the uploader says about where they came from. */
	public record Upload(byte[] content, String fileName, String sourceUrl, Instant retrievedAt) {
	}

	private final ReviewerAccess reviewerAccess;
	private final DocumentStore store;
	private final DataKind dataKind;
	private final TransactionSettings transactionSettings;
	private final Clock clock;
	private final long maxBytes;

	public DocumentService(ReviewerAccess reviewerAccess, DocumentStore store, DataKind dataKind,
			TransactionSettings transactionSettings, Clock clock,
			@Value("${regbridge.import.max-document-bytes:20971520}") long maxBytes) {
		if (maxBytes < 1 || maxBytes > DATABASE_MAX_BYTES) {
			throw new IllegalArgumentException("regbridge.import.max-document-bytes must be 1.." + DATABASE_MAX_BYTES
					+ "; got " + maxBytes);
		}
		this.reviewerAccess = reviewerAccess;
		this.store = store;
		this.dataKind = dataKind;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
		this.maxBytes = maxBytes;
	}

	/** Stores a document: 201 with its metadata, or 409 naming the document with the same bytes. */
	@Transactional
	public DocumentItem upload(UUID userId, Upload upload) {
		// 1. Input (no database access yet)
		if (upload == null || upload.content() == null || upload.content().length == 0) {
			throw new InvalidInputException("Part 'file' is required and must not be empty.");
		}
		if (upload.content().length > maxBytes) {
			throw new DocumentTooLargeException(upload.content().length, maxBytes);
		}
		String sourceUrl = httpUrl("sourceUrl", upload.sourceUrl());
		String fileName = fileName(upload.fileName());
		String contentType = DocumentFormat.detect(upload.content());
		String sha256 = sha256(upload.content());
		Instant retrievedAt = (upload.retrievedAt() != null ? upload.retrievedAt() : clock.instant())
				.truncatedTo(ChronoUnit.MICROS);

		// 2. Who, and which kind of data this database holds
		AppUser uploader = reviewerAccess.requireReviewer(userId);
		boolean real = dataKind.real();
		if (real && uploader.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealImport(uploader);
		}

		// 3. Store, unless the same bytes are already stored
		transactionSettings.auditActor(uploader.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);
		UUID id = store.store(new DocumentStore.NewDocument(upload.content(), sha256, contentType, fileName, sourceUrl,
				retrievedAt, uploader.getId(), !real))
				.orElseThrow(() -> {
					UUID existing = store.findIdBySha256(sha256).orElseThrow();
					return new DocumentAlreadyExistsException(existing, sha256, store.find(existing).orElseThrow().batches());
				});
		return get(id);
	}

	@Transactional(readOnly = true)
	public DocumentItem get(UUID id) {
		return store.find(id).orElseThrow(() -> new ResourceNotFoundException("document", id));
	}

	@Transactional(readOnly = true)
	public DocumentStore.Content content(UUID id) {
		return store.content(id).orElseThrow(() -> new ResourceNotFoundException("document", id));
	}

	static String sha256(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is always available", ex);
		}
	}

	/** A required absolute http(s) URL, e.g. the document's address on irdai.gov.in. */
	static String httpUrl(String field, String value) {
		if (value == null || value.isBlank()) {
			throw new InvalidInputException("Field '%s' is required.".formatted(field));
		}
		String url = value.strip();
		try {
			URI uri = URI.create(url);
			if (uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
				throw new IllegalArgumentException();
			}
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidInputException("Field '%s' must be an http or https URL; got '%s'.".formatted(field, url));
		}
		return url;
	}

	/** Only the name, never a client path; at most 255 characters. */
	static String fileName(String original) {
		if (original == null || original.isBlank()) {
			return null;
		}
		String name = original.replace('\\', '/');
		name = name.substring(name.lastIndexOf('/') + 1).strip();
		return name.isEmpty() ? null : name.length() > 255 ? name.substring(0, 255) : name;
	}
}
