package com.regbridge.core.imports;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Decides a document's content type from its bytes, never from what the client claims:
 * PDF by its "%PDF-" signature; otherwise it must be UTF-8 text without NUL bytes, and it is HTML
 * if it starts (after a BOM and whitespace) with "<!doctype html" or "<html", else plain text.
 */
final class DocumentFormat {

	static final String PDF = "application/pdf";
	static final String HTML = "text/html";
	static final String TEXT = "text/plain";

	private DocumentFormat() {
	}

	static String detect(byte[] content) {
		if (startsWith(content, "%PDF-".getBytes(StandardCharsets.US_ASCII))) {
			return PDF;
		}
		String text;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(content)).toString();
		}
		catch (CharacterCodingException ex) {
			throw new UnsupportedDocumentFormatException("The document is neither a PDF nor UTF-8 text.");
		}
		if (text.indexOf('\0') >= 0) {
			throw new UnsupportedDocumentFormatException("The document contains binary data.");
		}
		String start = text.replaceFirst("^\uFEFF", "").stripLeading().toLowerCase(Locale.ROOT);
		return start.startsWith("<!doctype html") || start.startsWith("<html") ? HTML : TEXT;
	}

	private static boolean startsWith(byte[] content, byte[] prefix) {
		if (content.length < prefix.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if (content[i] != prefix[i]) {
				return false;
			}
		}
		return true;
	}
}
