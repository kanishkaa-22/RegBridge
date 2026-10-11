package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * 409: only a decided record that still holds can be carried forward: an approved mapping, or a
 * confirmed and not withdrawn not-applicable decision.
 */
public class NotCarriableException extends ApiProblemException {

	public NotCarriableException(String resource, UUID id, String currentState, String required) {
		super(HttpStatus.CONFLICT, "not-carriable", "Not carriable",
				"%s %s is %s; only %s can be carried forward.".formatted(resource, id, currentState, required));
		property("sourceId", id);
		property("currentState", currentState);
	}
}
