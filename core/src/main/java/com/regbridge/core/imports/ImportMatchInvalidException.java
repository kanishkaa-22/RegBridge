package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 422: an item's match is not possible: matchRequirementId is not a current requirement of the regulation,
 * a requirement is matched twice, "new" names a section that is already current, or a retired section is unknown.
 */
public class ImportMatchInvalidException extends ApiProblemException {

	public ImportMatchInvalidException(String detail) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "import-match-invalid", "Import match invalid", detail);
	}
}
