package com.regbridge.core.imports;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 409: the regulation changed after the batch was created (a matched requirement is no longer current, a new
 * section appeared, or the new citation now exists). Reject or cancel it and create a new batch.
 */
public class ImportStaleException extends ApiProblemException {

	public ImportStaleException(UUID batchId, List<String> sections) {
		super(HttpStatus.CONFLICT, "import-stale", "Import stale",
				"Import %s no longer matches the regulation's current requirements (%s); reject or cancel it and create a new batch."
						.formatted(batchId, String.join(", ", sections)));
		property("batchId", batchId);
		property("sections", sections);
	}
}
