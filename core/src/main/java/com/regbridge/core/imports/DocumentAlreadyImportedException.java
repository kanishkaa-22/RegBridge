package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the document was already imported by a confirmed batch; a document is imported at most once. */
public class DocumentAlreadyImportedException extends ApiProblemException {

	public DocumentAlreadyImportedException(UUID documentId, UUID batchId) {
		super(HttpStatus.CONFLICT, "document-already-imported", "Document already imported",
				"Document %s was already imported by confirmed batch %s.".formatted(documentId, batchId));
		property("documentId", documentId);
		property("batchId", batchId);
	}
}
