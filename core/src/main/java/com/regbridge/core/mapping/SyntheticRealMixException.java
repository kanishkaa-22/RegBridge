package com.regbridge.core.mapping;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: a mapping or applicability decision can't link synthetic test data with real data (the database triggers refuse it too). */
public class SyntheticRealMixException extends ApiProblemException {

	public SyntheticRealMixException(boolean requirementSynthetic) {
		this(requirementSynthetic, "artifact");
	}

	/** For other combinations, e.g. a document and a regulation in an import. */
	public SyntheticRealMixException(String detail) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "synthetic-real-mix", "Synthetic and real data can't be mixed", detail);
	}

	/** @param other what the requirement is combined with, e.g. "artifact" or "product" */
	public SyntheticRealMixException(boolean requirementSynthetic, String other) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "synthetic-real-mix", "Synthetic and real data can't be mixed",
				requirementSynthetic
						? "The requirement is synthetic test data but the %s is real.".formatted(other)
						: "The requirement is real but the %s is synthetic test data.".formatted(other));
	}
}
