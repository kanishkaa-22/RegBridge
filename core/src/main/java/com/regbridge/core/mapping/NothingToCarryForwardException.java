package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: the source already uses the newest wording (and the newest artifact version): nothing to carry forward to. */
public class NothingToCarryForwardException extends ApiProblemException {

	public NothingToCarryForwardException(String resource, UUID id, String detail) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "nothing-to-carry-forward", "Nothing to carry forward",
				"%s %s: %s".formatted(resource, id, detail));
		property("sourceId", id);
	}
}
