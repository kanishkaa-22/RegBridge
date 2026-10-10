package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the decision already has a pending or confirmed withdrawal. */
public class WithdrawalExistsException extends ApiProblemException {

	public WithdrawalExistsException(UUID decisionId, UUID withdrawalId, ApplicabilityStatus withdrawalStatus) {
		super(HttpStatus.CONFLICT, "withdrawal-exists", "Withdrawal exists",
				(withdrawalStatus == ApplicabilityStatus.pending
						? "Applicability decision %s already has a pending withdrawal (%s); confirm or reject it first."
						: "Applicability decision %s was already withdrawn (%s).")
						.formatted(decisionId, withdrawalId));
		property("decisionId", decisionId);
		property("withdrawalId", withdrawalId);
		property("withdrawalStatus", withdrawalStatus);
	}
}
