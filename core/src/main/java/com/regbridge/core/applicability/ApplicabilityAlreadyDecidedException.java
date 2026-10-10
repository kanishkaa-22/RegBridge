package com.regbridge.core.applicability;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: only pending applicability records can be confirmed or rejected; this one already was. */
public class ApplicabilityAlreadyDecidedException extends ApiProblemException {

	public ApplicabilityAlreadyDecidedException(UUID decisionId, ApplicabilityStatus currentStatus, String reviewedBy,
			Instant reviewedAt) {
		super(HttpStatus.CONFLICT, "applicability-already-decided", "Applicability decision already decided",
				"Applicability decision %s was already %s by %s at %s; only pending decisions can be confirmed or rejected."
						.formatted(decisionId, currentStatus, reviewedBy, reviewedAt));
		property("decisionId", decisionId);
		property("currentStatus", currentStatus);
		property("reviewedBy", reviewedBy);
		property("reviewedAt", reviewedAt);
	}
}
