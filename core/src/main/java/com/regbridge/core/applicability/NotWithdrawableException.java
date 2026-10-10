package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: only a confirmed not_applicable decision can be withdrawn (a pending one is rejected instead). */
public class NotWithdrawableException extends ApiProblemException {

	public NotWithdrawableException(UUID decisionId, ApplicabilityKind kind, ApplicabilityStatus currentStatus) {
		super(HttpStatus.CONFLICT, "not-withdrawable", "Not withdrawable",
				detail(decisionId, kind, currentStatus));
		property("decisionId", decisionId);
		property("kind", kind);
		property("currentStatus", currentStatus);
	}

	private static String detail(UUID decisionId, ApplicabilityKind kind, ApplicabilityStatus status) {
		if (kind == ApplicabilityKind.withdrawal) {
			return "Applicability record %s is itself a withdrawal; only a confirmed not-applicable decision can be withdrawn."
					.formatted(decisionId);
		}
		return status == ApplicabilityStatus.pending
				? "Applicability decision %s is still pending; reject it instead of withdrawing it.".formatted(decisionId)
				: "Applicability decision %s was rejected and never took effect; there is nothing to withdraw."
						.formatted(decisionId);
	}
}
