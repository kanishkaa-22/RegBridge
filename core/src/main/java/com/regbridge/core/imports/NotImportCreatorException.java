package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: only the reviewer who created an import can cancel it (others reject it, with a reason). */
public class NotImportCreatorException extends ApiProblemException {

	public NotImportCreatorException(UUID batchId, String createdBy) {
		super(HttpStatus.FORBIDDEN, "not-import-creator", "Not the import's creator",
				"Only %s, who created import %s, can cancel it; other reviewers reject it with a comment."
						.formatted(createdBy, batchId));
		property("batchId", batchId);
	}
}
