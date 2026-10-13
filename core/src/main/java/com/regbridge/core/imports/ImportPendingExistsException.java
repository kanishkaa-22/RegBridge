package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the regulation (or new citation) already has a pending import; confirm, reject or cancel it first. */
public class ImportPendingExistsException extends ApiProblemException {

	public ImportPendingExistsException(String target, UUID pendingBatchId) {
		super(HttpStatus.CONFLICT, "import-pending-exists", "Import pending",
				"%s already has a pending import (%s); confirm, reject or cancel it first.".formatted(target, pendingBatchId));
		property("pendingBatchId", pendingBatchId);
	}
}
