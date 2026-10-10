package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 403: nobody approves or rejects a mapping they created (maker-checker). */
public class MakerCheckerException extends ApiProblemException {

	public MakerCheckerException(UUID mappingId, String createdBy) {
		super(HttpStatus.FORBIDDEN, "maker-checker", "Maker-checker",
				"%s created mapping %s; another reviewer must approve or reject it.".formatted(createdBy, mappingId));
		property("mappingId", mappingId);
		property("createdBy", createdBy);
	}
}
