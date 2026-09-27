package com.regbridge.core.mapping;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 400: the comment is longer than allowed. */
public class CommentTooLongException extends ApiProblemException {

	public CommentTooLongException(int length, int maxLength) {
		super(HttpStatus.BAD_REQUEST, "comment-too-long", "Comment too long",
				"The comment has %d characters; the maximum is %d.".formatted(length, maxLength));
		property("maxLength", maxLength);
	}
}
