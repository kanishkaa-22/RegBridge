package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the requirement x product pair already has an active (pending or confirmed) not_applicable decision. */
public class ApplicabilityDecisionExistsException extends ApiProblemException {

	public ApplicabilityDecisionExistsException(String section, String productCode, UUID existingId,
			ApplicabilityStatus existingStatus) {
		super(HttpStatus.CONFLICT, "applicability-decision-exists", "Applicability decision exists",
				"Requirement '%s' x product %s already has a %s not-applicable decision (%s)%s."
						.formatted(section, productCode, existingStatus, existingId,
								existingStatus == ApplicabilityStatus.pending ? "; confirm or reject it first"
										: "; withdraw it first to change it"));
		property("existingDecisionId", existingId);
		property("existingStatus", existingStatus);
	}
}
