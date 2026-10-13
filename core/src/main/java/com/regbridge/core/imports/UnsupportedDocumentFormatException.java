package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 415: only PDF (recognised by its %PDF- signature), HTML and plain UTF-8 text are accepted. */
public class UnsupportedDocumentFormatException extends ApiProblemException {

	public UnsupportedDocumentFormatException(String detail) {
		super(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-document-format", "Unsupported document format",
				detail + " Accepted: PDF, HTML, plain text (UTF-8).");
	}
}
