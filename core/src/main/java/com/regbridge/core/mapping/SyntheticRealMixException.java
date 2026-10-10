package com.regbridge.core.mapping;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: a mapping can't link synthetic test data with real data (the database trigger refuses it too). */
public class SyntheticRealMixException extends ApiProblemException {

	public SyntheticRealMixException(boolean requirementSynthetic) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "synthetic-real-mix", "Synthetic and real data can't be mixed",
				requirementSynthetic
						? "The requirement is synthetic test data but the artifact is real."
						: "The requirement is real but the artifact is synthetic test data.");
	}
}
