package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: no applicability decision with this id. */
public class ApplicabilityNotFoundException extends ApiProblemException {

	public ApplicabilityNotFoundException(UUID decisionId) {
		super(HttpStatus.NOT_FOUND, "applicability-decision-not-found", "Applicability decision not found",
				"No applicability decision with id " + decisionId + ".");
		property("decisionId", decisionId);
	}
}
