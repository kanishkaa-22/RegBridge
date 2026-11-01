package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;

/**
 * Text extraction and page images on PDFs these tests make themselves (never a real document): a born-digital page,
 * an invisible OCR-style layer, a page without text, and PDFs whose own permissions forbid extracting or printing.
 */
class DocumentTextTest {

	/** One page of a test PDF: its lines, drawn visibly or invisibly (as an OCR layer over a scan is). */
	record TestPage(boolean invisible, String... lines) {
	}

	static byte[] pdf(TestPage... pages) {
		return pdf(null, pages);
	}

	/** A PDF with these pages; with a protection policy, encrypted with its permissions. */
	static byte[] pdf(StandardProtectionPolicy protection, TestPage... pages) {
		try (PDDocument document = new PDDocument()) {
			PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
			for (TestPage testPage : pages) {
				PDPage page = new PDPage();
				document.addPage(page);
				if (testPage.lines().length == 0) {
					continue;
				}
				try (PDPageContentStream content = new PDPageContentStream(document, page)) {
					content.beginText();
					content.setFont(font, 11);
					if (testPage.invisible()) {
						content.setRenderingMode(RenderingMode.NEITHER);
					}
					content.newLineAtOffset(72, 700);
					for (String line : testPage.lines()) {
						content.showText(line);
						content.newLineAtOffset(0, -14);
					}
					content.endText();
				}
			}
			if (protection != null) {
				document.protect(protection);
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * Justified text as word processors write it, without space characters: line 1 draws each word on its own, moved
	 * along by its width plus a gap; line 2 is one TJ array with a gap (negative kerning) between the words.
	 */
	static byte[] justifiedPdf() {
		try (PDDocument document = new PDDocument()) {
			PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
			PDPage page = new PDPage();
			document.addPage(page);
			try (PDPageContentStream content = new PDPageContentStream(document, page)) {
				content.beginText();
				content.setFont(font, 11);
				content.newLineAtOffset(72, 700);
				float moved = 0;
				for (String word : "honestly and fairly at all stages".split(" ")) {
					content.showText(word);
					float step = font.getStringWidth(word) / 1000 * 11 + 4.5f;
					content.newLineAtOffset(step, 0);
					moved += step;
				}
				content.newLineAtOffset(-moved, -14);
				content.showTextWithPositioning(new Object[] { "The insurer shall", -450f, "also", -450f, "pay" });
				content.endText();
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static StandardProtectionPolicy protection(String userPassword, boolean extract, boolean print) {
		AccessPermission permissions = new AccessPermission();
		permissions.setCanExtractContent(extract);
		permissions.setCanPrint(print);
		StandardProtectionPolicy policy = new StandardProtectionPolicy("test-owner-password", userPassword, permissions);
		policy.setEncryptionKeyLength(256);
		return policy;
	}

	@Test
	void aBornDigitalPdfGivesEachPagesTextWithItsLineBreaksAndSource() {
		DocumentText.Extraction text = DocumentText.extract(pdf(
				new TestPage(false, "12.3. The decision on the proposal shall be com-", "municated within 7 days."),
				new TestPage(false, "13. Declaration")), "application/pdf");

		assertThat(text.status()).isEqualTo(DocumentText.Status.extracted);
		assertThat(text.pageCount()).isEqualTo(2);
		assertThat(text.pages()).extracting(DocumentText.Page::number, DocumentText.Page::source)
				.containsExactly(org.assertj.core.groups.Tuple.tuple(1, DocumentText.Source.text_layer),
						org.assertj.core.groups.Tuple.tuple(2, DocumentText.Source.text_layer));
		assertThat(text.pages().getFirst().text())
				.isEqualTo("12.3. The decision on the proposal shall be com-\nmunicated within 7 days.");
		assertThat(text.pages().get(1).text()).isEqualTo("13. Declaration");
	}

	@Test
	void wordsDrawnApartWithoutSpaceCharactersKeepTheirSpaces() {
		// a dry run of the master circular showed words joined ("fairlyat", "shallalso"): justified text often has no
		// space characters, so the gap between the words must become a space
		String text = DocumentText.extract(justifiedPdf(), "application/pdf").pages().getFirst().text();
		assertThat(text).contains("honestly and fairly at all stages").contains("The insurer shall also pay")
				.doesNotContain("fairlyat").doesNotContain("shallalso");
	}

	@Test
	void anInvisibleTextLayerIsOcrAndAPageWithoutTextIsNone() {
		DocumentText.Extraction text = DocumentText.extract(pdf(new TestPage(true, "CHAPTER 111 PROPOSAL"),
				new TestPage(false)), "application/pdf");

		assertThat(text.status()).isEqualTo(DocumentText.Status.extracted);
		assertThat(text.pages().getFirst().source()).isEqualTo(DocumentText.Source.ocr_layer);
		assertThat(text.pages().getFirst().text()).isEqualTo("CHAPTER 111 PROPOSAL");
		assertThat(text.pages().get(1)).isEqualTo(new DocumentText.Page(2, DocumentText.Source.none, ""));
	}

	@Test
	void aPdfThatForbidsExtractingTextIsHonouredOnlyItsPageCountIsKept() {
		byte[] restricted = pdf(protection("", false, true), new TestPage(false, "Clause 1"),
				new TestPage(false, "Clause 2"), new TestPage(false, "Clause 3"));

		DocumentText.Extraction text = DocumentText.extract(restricted, "application/pdf");

		assertThat(text.status()).isEqualTo(DocumentText.Status.not_permitted);
		assertThat(text.pageCount()).isEqualTo(3);
		assertThat(text.pages()).isEmpty();
	}

	@Test
	void anEncryptedPdfThatAllowsExtractingIsExtracted() {
		DocumentText.Extraction text = DocumentText.extract(pdf(protection("", true, true),
				new TestPage(false, "Clause 1")), "application/pdf");
		assertThat(text.status()).isEqualTo(DocumentText.Status.extracted);
		assertThat(text.pages().getFirst().text()).isEqualTo("Clause 1");
	}

	@Test
	void aPdfThatNeedsAPasswordOrIsDamagedFails() {
		assertThat(DocumentText.extract(pdf(protection("open-sesame", true, true), new TestPage(false, "x")),
				"application/pdf")).isEqualTo(new DocumentText.Extraction(DocumentText.Status.failed, null, List.of()));
		assertThat(DocumentText.extract("%PDF-1.7 not really a pdf".getBytes(StandardCharsets.US_ASCII),
				"application/pdf").status()).isEqualTo(DocumentText.Status.failed);
	}

	@Test
	void plainTextIsOnePageWithoutNulCharactersAndHtmlIsNotSupported() {
		String text = "Regulation 14(5)" + (char) 0 + " The insurer shall";
		DocumentText.Extraction plain = DocumentText.extract(text.getBytes(StandardCharsets.UTF_8), "text/plain");
		assertThat(plain.status()).isEqualTo(DocumentText.Status.extracted);
		assertThat(plain.pages()).containsExactly(new DocumentText.Page(1, DocumentText.Source.text_layer,
				"Regulation 14(5) The insurer shall"));
		assertThat(DocumentText.extract("   ".getBytes(StandardCharsets.UTF_8), "text/plain").pages())
				.containsExactly(new DocumentText.Page(1, DocumentText.Source.none, ""));
		assertThat(DocumentText.extract("<p>x</p>".getBytes(StandardCharsets.UTF_8), "text/html"))
				.isEqualTo(new DocumentText.Extraction(DocumentText.Status.not_supported, null, List.of()));
	}

	@Test
	void aPageImageIsAPngOfThatPageEvenWhereExtractingIsForbidden() {
		byte[] restricted = pdf(protection("", false, true), new TestPage(false, "Clause 1"), new TestPage(false, "2"));
		byte[] png = PageImages.png(restricted, "application/pdf", 2);
		assertThat(png).startsWith(0x89, 'P', 'N', 'G');
		assertThat(png.length).isGreaterThan(1000);
	}

	@Test
	void noImageForAMissingPageAPdfThatForbidsPrintingOrAnotherFormat() {
		byte[] twoPages = pdf(new TestPage(false, "1"), new TestPage(false, "2"));
		assertThatThrownBy(() -> PageImages.png(twoPages, "application/pdf", 3))
				.isInstanceOf(DocumentPageNotFoundException.class).hasMessage("The document has 2 page(s); there is no page 3.");
		assertThatThrownBy(() -> PageImages.png(twoPages, "application/pdf", 0))
				.isInstanceOf(DocumentPageNotFoundException.class);
		assertThatThrownBy(() -> PageImages.png(pdf(protection("", true, false), new TestPage(false, "x")),
				"application/pdf", 1))
				.isInstanceOf(PageImageNotAvailableException.class).hasMessageContaining("forbid printing");
		assertThatThrownBy(() -> PageImages.png("text".getBytes(StandardCharsets.UTF_8), "text/plain", 1))
				.isInstanceOf(PageImageNotAvailableException.class).hasMessageContaining("Only PDF documents");
	}
}
