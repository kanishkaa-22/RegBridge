package com.regbridge.core.mapping;

import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: only pending mappings can be decided; this one already was. */
public class MappingAlreadyDecidedException extends ApiProblemException {

	public MappingAlreadyDecidedException(UUID mappingId, MappingStatus currentStatus, String reviewedBy,
			Instant reviewedAt) {
		super(HttpStatus.CONFLICT, "mapping-already-decided", "Mapping already decided",
				"Mapping %s was already %s by %s at %s; only pending mappings can be decided."
						.formatted(mappingId, currentStatus, reviewedBy, reviewedAt));
		property("mappingId", mappingId);
		property("currentStatus", currentStatus);
		property("reviewedBy", reviewedBy);
		property("reviewedAt", reviewedAt);
	}
}
