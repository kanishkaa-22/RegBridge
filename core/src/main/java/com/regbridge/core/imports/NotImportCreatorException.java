package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 403: only the reviewer who created an import can cancel it (others reject it, with a reason). An import the AI
 * service proposed can't be cancelled at all (the service never decides): a reviewer rejects it.
 */
public class NotImportCreatorException extends ApiProblemException {

	public NotImportCreatorException(UUID batchId, String createdBy) {
		this("Only %s, who created import %s, can cancel it; other reviewers reject it with a comment."
				.formatted(createdBy, batchId), batchId);
	}

	private NotImportCreatorException(String detail, UUID batchId) {
		super(HttpStatus.FORBIDDEN, "not-import-creator", "Not the import's creator", detail);
		property("batchId", batchId);
	}

	static NotImportCreatorException aiProposed(UUID batchId) {
		return new NotImportCreatorException(("Import %s was proposed by the AI service and can't be cancelled; "
				+ "reject it with a comment instead.").formatted(batchId), batchId);
	}
}
