package com.regbridge.core.imports;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * The text of a document, page by page (PDFBox, local; no network). Pure logic: bytes in, pages out.
 * <ul>
 * <li>A PDF whose own permissions forbid extracting text is honoured: nothing is extracted (not_permitted), only its
 * page count is kept. A PDF that needs a password to open, or can't be read, is failed.</li>
 * <li>Each page says where its text came from: the document's own text layer, an invisible OCR layer over a scanned
 * image (most of its characters drawn invisibly; OCR may contain recognition errors), or none.</li>
 * <li>Text is kept in the document's content order (not re-sorted by position), so a bilingual page keeps each
 * language's paragraphs together; line breaks are kept (the verbatim check needs them for hyphenated words).</li>
 * <li>Plain text is one page; HTML has no pages to extract (not_supported).</li>
 * </ul>
 */
public final class DocumentText {

	/** What extracting gave (source_document.text_extraction, V11). */
	public enum Status {
		extracted, not_permitted, not_supported, failed
	}

	/** Where a page's text came from (document_page.text_source, V11). */
	public enum Source {
		text_layer, ocr_layer, none
	}

	public record Page(int number, Source source, String text) {
	}

	/** @param pageCount null when the file couldn't be read */
	public record Extraction(Status status, Integer pageCount, List<Page> pages) {

		static Extraction of(Status status, Integer pageCount) {
			return new Extraction(status, pageCount, List.of());
		}
	}

	/** PostgreSQL text can't hold the NUL character; a PDF's text layer sometimes contains it. */
	private static final String NUL = String.valueOf((char) 0);

	private DocumentText() {
	}

	public static Extraction extract(byte[] content, String contentType) {
		return switch (contentType) {
			case "application/pdf" -> pdf(content);
			case "text/plain" -> {
				String text = clean(new String(content, StandardCharsets.UTF_8));
				yield new Extraction(Status.extracted, 1,
						List.of(new Page(1, text.isBlank() ? Source.none : Source.text_layer, text.isBlank() ? "" : text)));
			}
			default -> Extraction.of(Status.not_supported, null);
		};
	}

	private static Extraction pdf(byte[] content) {
		try (PDDocument document = Loader.loadPDF(content)) {
			int pageCount = document.getNumberOfPages();
			if (pageCount < 1) {
				return Extraction.of(Status.failed, null);
			}
			if (!document.getCurrentAccessPermission().canExtractContent()) {
				return Extraction.of(Status.not_permitted, pageCount);
			}
			List<Page> pages = new ArrayList<>(pageCount);
			for (int number = 1; number <= pageCount; number++) {
				pages.add(page(document, number));
			}
			return new Extraction(Status.extracted, pageCount, pages);
		}
		catch (IOException | RuntimeException ex) {
			// includes InvalidPasswordException: a PDF that needs a password to open is not read
			return Extraction.of(Status.failed, null);
		}
	}

	private static Page page(PDDocument document, int number) throws IOException {
		CountingStripper stripper = new CountingStripper();
		stripper.setStartPage(number);
		stripper.setEndPage(number);
		String text = clean(stripper.getText(document)).strip();
		if (text.isEmpty()) {
			return new Page(number, Source.none, "");
		}
		return new Page(number, stripper.invisible > stripper.visible ? Source.ocr_layer : Source.text_layer, text);
	}

	private static String clean(String text) {
		return text.replace(NUL, "");
	}

	/** Counts the characters drawn invisibly (rendering mode "neither": the typical OCR layer) and visibly. */
	private static final class CountingStripper extends PDFTextStripper {

		private int invisible;
		private int visible;

		CountingStripper() {
			// the same text on every machine (PDFBox would use the system's line separator, \r\n on Windows)
			setLineSeparator("\n");
		}

		@Override
		protected void processTextPosition(TextPosition text) {
			if (getGraphicsState().getTextState().getRenderingMode() == RenderingMode.NEITHER) {
				invisible++;
			}
			else {
				visible++;
			}
			super.processTextPosition(text);
		}
	}
}
