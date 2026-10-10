package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 422: a not-applicable decision belongs to one requirement version. Old wording can't get a new one,
 * and a proposal whose requirement got new wording in the meantime can't be confirmed (reject it and
 * assess the current version).
 */
public class ApplicabilityRequirementSupersededException extends ApiProblemException {

	public ApplicabilityRequirementSupersededException(UUID requirementId, String section, UUID currentVersionId,
			boolean confirming) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "requirement-superseded", "Requirement superseded",
				"Requirement %s (%s) is old wording. %s %s".formatted(requirementId, section,
						confirming ? "This proposal can't be confirmed; reject it."
								: "Decisions are made per requirement version.",
						currentVersionId == null ? "No current version exists."
								: "Assess the current version " + currentVersionId + " instead."));
		property("requirementId", requirementId);
		property("currentVersionId", currentVersionId);
	}
}
