package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: whoever proposed an applicability record (or its withdrawal) can't confirm or reject it. */
public class ApplicabilityMakerCheckerException extends ApiProblemException {

	public ApplicabilityMakerCheckerException(UUID decisionId, ApplicabilityKind kind, String createdBy) {
		super(HttpStatus.FORBIDDEN, "maker-checker", "Maker-checker",
				"%s proposed %s %s; another reviewer must confirm or reject it."
						.formatted(createdBy, kind == ApplicabilityKind.withdrawal ? "withdrawal" : "applicability decision",
								decisionId));
		property("decisionId", decisionId);
		property("createdBy", createdBy);
	}
}
