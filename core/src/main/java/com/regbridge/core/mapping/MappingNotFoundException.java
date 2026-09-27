package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: no mapping with this id. */
public class MappingNotFoundException extends ApiProblemException {

	public MappingNotFoundException(UUID mappingId) {
		super(HttpStatus.NOT_FOUND, "mapping-not-found", "Mapping not found",
				"No mapping with id " + mappingId + ".");
		property("mappingId", mappingId);
	}
}
