package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: only pending imports can be confirmed, rejected or cancelled. */
public class ImportAlreadyDecidedException extends ApiProblemException {

	public ImportAlreadyDecidedException(UUID batchId, ImportStatus status) {
		super(HttpStatus.CONFLICT, "import-already-decided", "Import already decided",
				"Import %s is already %s; only pending imports can be decided.".formatted(batchId, status));
		property("batchId", batchId);
		property("currentStatus", status);
	}
}
