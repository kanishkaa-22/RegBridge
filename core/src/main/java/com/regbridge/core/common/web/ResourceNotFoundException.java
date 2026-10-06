package com.regbridge.core.common.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;

/** 404 for a detail endpoint, e.g. type "regulation-not-found", detail "No regulation with id ...". */
public class ResourceNotFoundException extends ApiProblemException {

	public ResourceNotFoundException(String resource, UUID id) {
		super(HttpStatus.NOT_FOUND, resource + "-not-found",
				Character.toUpperCase(resource.charAt(0)) + resource.substring(1) + " not found",
				"No " + resource + " with id " + id + ".");
		property("id", id);
	}
}
