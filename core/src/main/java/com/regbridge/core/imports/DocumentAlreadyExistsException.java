package com.regbridge.core.imports;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: a document with the same SHA-256 is already stored; use its id (e.g. for a new batch after a rejection). */
public class DocumentAlreadyExistsException extends ApiProblemException {

	public DocumentAlreadyExistsException(UUID existingDocumentId, String sha256, List<DocumentItem.BatchRef> batches) {
		super(HttpStatus.CONFLICT, "document-already-exists", "Document already exists",
				"A document with SHA-256 %s is already stored (%s); use that id.".formatted(sha256, existingDocumentId));
		property("existingDocumentId", existingDocumentId);
		property("batches", batches);
	}
}
