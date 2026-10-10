package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: this requirement + artifact pair already has a mapping (AI-suggested or manual, any status). */
public class MappingAlreadyExistsException extends ApiProblemException {

	public MappingAlreadyExistsException(String section, String artifactCode, int artifactVersion, UUID existingId,
			MappingStatus existingStatus, MappingOrigin existingOrigin) {
		super(HttpStatus.CONFLICT, "mapping-already-exists", "Mapping already exists",
				"Requirement '%s' is already mapped to artifact %s v%d (mapping %s, status %s)."
						.formatted(section, artifactCode, artifactVersion, existingId, existingStatus));
		property("existingMappingId", existingId);
		property("existingStatus", existingStatus);
		property("existingOrigin", existingOrigin);
	}
}
