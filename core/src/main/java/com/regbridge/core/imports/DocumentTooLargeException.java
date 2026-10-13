package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 413: the uploaded file is larger than regbridge.import.max-document-bytes. */
public class DocumentTooLargeException extends ApiProblemException {

	public DocumentTooLargeException(long size, long maxBytes) {
		super(HttpStatus.PAYLOAD_TOO_LARGE, "document-too-large", "Document too large",
				size < 0 ? "The document is larger than the maximum of %d bytes.".formatted(maxBytes)
						: "The document has %d bytes; the maximum is %d.".formatted(size, maxBytes));
		property("maxBytes", maxBytes);
	}
}
