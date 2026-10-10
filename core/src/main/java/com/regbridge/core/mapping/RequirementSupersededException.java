package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: new mappings must point to the current wording of a requirement. */
public class RequirementSupersededException extends ApiProblemException {

	public RequirementSupersededException(UUID requirementId, String section, UUID currentVersionId) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "requirement-superseded", "Requirement superseded",
				currentVersionId == null
						? "Requirement %s (%s) is old wording and has no current version.".formatted(requirementId, section)
						: "Requirement %s (%s) is old wording; map the current version %s instead."
								.formatted(requirementId, section, currentVersionId));
		property("requirementId", requirementId);
		property("currentVersionId", currentVersionId);
	}
}
