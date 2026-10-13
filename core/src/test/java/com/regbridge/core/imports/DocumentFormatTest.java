package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** The content type comes from the bytes, never from the client. No Spring. */
class DocumentFormatTest {

	/** The byte-order mark, built from its code point (no escape a tool could turn into the raw character). */
	private static final String BOM = String.valueOf((char) 0xFEFF);

	@Test
	void pdfIsRecognisedByItsSignature() {
		assertThat(DocumentFormat.detect(bytes("%PDF-1.7\n%âãÏÓ binary follows"))).isEqualTo("application/pdf");
	}

	@Test
	void htmlStartsWithADoctypeOrHtmlTagAfterABomAndWhitespace() {
		assertThat(DocumentFormat.detect(bytes(BOM + "  \n<!DOCTYPE html><html><body>Circular</body></html>"))).isEqualTo("text/html");
		assertThat(DocumentFormat.detect(bytes("<HTML lang=\"en\">"))).isEqualTo("text/html");
	}

	@Test
	void otherUtf8TextIsPlainTextInAnyScript() {
		assertThat(DocumentFormat.detect(bytes("<p>not a page</p>"))).isEqualTo("text/plain");
		assertThat(DocumentFormat.detect(bytes("बीमा विनियम 11(3)"))).isEqualTo("text/plain");
	}

	@Test
	void binaryThatIsNotAPdfIs415() {
		assertThatThrownBy(() -> DocumentFormat.detect(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a}))
				.isInstanceOf(UnsupportedDocumentFormatException.class).hasMessageStartingWith("The document is neither");
		assertThatThrownBy(() -> DocumentFormat.detect(new byte[] {'P', 'K', 3, 4, 0, 0}))   // e.g. DOCX (zip)
				.isInstanceOf(UnsupportedDocumentFormatException.class).hasMessageContaining("binary data");
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}
}
