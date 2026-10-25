package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: the document has no page with this number. */
public class DocumentPageNotFoundException extends ApiProblemException {

	public DocumentPageNotFoundException(int pageNumber, int pageCount) {
		super(HttpStatus.NOT_FOUND, "document-page-not-found", "Page not found",
				"The document has %d page(s); there is no page %d.".formatted(pageCount, pageNumber));
		property("pageCount", pageCount);
	}
}
