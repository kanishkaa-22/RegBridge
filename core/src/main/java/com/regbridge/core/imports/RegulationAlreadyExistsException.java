package com.regbridge.core.imports;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the citation already exists for this regulator; import a new version with its regulationId instead. */
public class RegulationAlreadyExistsException extends ApiProblemException {

	public RegulationAlreadyExistsException(String citation, UUID regulationId) {
		super(HttpStatus.CONFLICT, "regulation-already-exists", "Regulation already exists",
				"Regulation %s already exists (%s); import a new version with \"regulationId\" instead."
						.formatted(citation, regulationId));
		property("regulationId", regulationId);
	}
}
