package com.regbridge.core.imports;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 422: the batch can't be confirmed yet: the verbatim check could not confirm these items' text, and the confirming
 * reviewer hasn't signed them off (compared each with the page, with a reason).
 */
public class VerbatimSignOffMissingException extends ApiProblemException {

	public VerbatimSignOffMissingException(UUID batchId, List<String> sections) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "verbatim-sign-off-missing", "Verbatim check not signed off",
				"The verbatim check could not confirm the text of %s. Compare each with the document's page and sign it off "
						.formatted(String.join(", ", sections)) + "with a reason, or reject the batch.");
		property("batchId", batchId);
		property("sections", sections);
	}
}
