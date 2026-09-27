package com.regbridge.core.common.web;

import org.springframework.http.HttpStatus;

/** 400: the request itself is malformed (bad header, bad value). */
public class InvalidInputException extends ApiProblemException {

	public InvalidInputException(String detail) {
		super(HttpStatus.BAD_REQUEST, "invalid-input", "Invalid input", detail);
	}
}
