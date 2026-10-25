package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 422: this document's pages can't be shown as images (not a PDF, printing forbidden, or unreadable). */
public class PageImageNotAvailableException extends ApiProblemException {

	public PageImageNotAvailableException(String detail) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "page-image-not-available", "No page image", detail);
	}
}
