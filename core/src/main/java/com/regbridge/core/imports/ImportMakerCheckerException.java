package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: whoever created an import can't confirm or reject it (cancelling is theirs). */
public class ImportMakerCheckerException extends ApiProblemException {

	public ImportMakerCheckerException(UUID batchId, String createdBy) {
		super(HttpStatus.FORBIDDEN, "maker-checker", "Maker-checker",
				"%s created import %s; another reviewer must confirm or reject it.".formatted(createdBy, batchId));
		property("batchId", batchId);
		property("createdBy", createdBy);
	}
}
