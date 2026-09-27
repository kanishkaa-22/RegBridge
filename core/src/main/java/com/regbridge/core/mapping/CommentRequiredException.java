package com.regbridge.core.mapping;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 400: a rejection must say why. */
public class CommentRequiredException extends ApiProblemException {

	public CommentRequiredException() {
		super(HttpStatus.BAD_REQUEST, "comment-required", "Comment required",
				"A rejection must say why: send a non-blank \"comment\" in the request body.");
	}
}
