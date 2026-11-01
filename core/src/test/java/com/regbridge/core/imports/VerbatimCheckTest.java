package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import com.regbridge.core.imports.DocumentText.Page;
import com.regbridge.core.imports.DocumentText.Source;
import com.regbridge.core.imports.VerbatimCheck.Status;
import org.junit.jupiter.api.Test;

/**
 * The verbatim check: layout is ignored (line breaks, spaces, line-end hyphens, ligatures, repeated headers and
 * footers), wording is not. The texts are made up, shaped like a real circular's pages (never real text).
 */
class VerbatimCheckTest {

	private static final String FOOTER = "%d | Page";

	// ---------------- the patterns: matching and non-matching examples ----------------

	@Test
	void whitespaceMatchesSpacesTabsLineBreaksAndNoBreakSpaces() {
		for (String matching : new String[] { " ", "   ", "\t", "\n", "\r\n", " \n  ", String.valueOf((char) 0xA0),
				String.valueOf((char) 0x202F) }) {
			assertThat(VerbatimCheck.WHITESPACE.matcher(matching).matches()).as("[%s]", matching).isTrue();
		}
		for (String nonMatching : new String[] { "", "a", "-", "_", ".", String.valueOf((char) 0x200B) }) {
			assertThat(VerbatimCheck.WHITESPACE.matcher(nonMatching).matches()).as("[%s]", nonMatching).isFalse();
		}
	}

	@Test
	void aLineEndHyphenIsOnlyBetweenLettersAcrossALineBreak() {
		for (String matching : new String[] { "com-\nmunicated", "com- \n  municated", "com-\r\nmunicated", "pièce-\nmeal",
				"e--\nproposal" }) {
			assertThat(VerbatimCheck.LINE_END_HYPHEN.matcher(matching).find()).as(matching).isTrue();
		}
		for (String nonMatching : new String[] { "piece-meal", "12-\n13", "com -\nmunicated", "com-\n\n", "-\nword",
				"policy -\n holder" }) {
			assertThat(VerbatimCheck.LINE_END_HYPHEN.matcher(nonMatching).find()).as(nonMatching).isFalse();
		}
	}

	@Test
	void digitsMakeNumberedFootersAlike() {
		assertThat(VerbatimCheck.lineKey("142 | Page ")).isEqualTo(VerbatimCheck.lineKey("143  |  Page"))
				.isEqualTo("# | Page");
		assertThat(VerbatimCheck.DIGITS.matcher("2024").matches()).isTrue();
		assertThat(VerbatimCheck.DIGITS.matcher("IV").matches()).isFalse();
		assertThat(VerbatimCheck.DIGITS.matcher("").matches()).isFalse();
	}

	@Test
	void canonicalJoinsOrKeepsLineEndHyphensSpellsOutLigaturesAndCollapsesSpaces() {
		String fi = String.valueOf((char) 0xFB01);
		assertThat(VerbatimCheck.canonical("  the  pro-\nposal ", true)).isEqualTo("the proposal");
		assertThat(VerbatimCheck.canonical("piece-\nmeal", false)).isEqualTo("piece-meal");
		assertThat(VerbatimCheck.canonical("con" + fi + "rmed", true)).isEqualTo("confirmed");
		assertThat(VerbatimCheck.canonical("a\tb\n\nc", true)).isEqualTo("a b c");
		// the master circular's Para 14.1 prints "e-" plus a line-end hyphen: joined, it reads "e-proposal"
		assertThat(VerbatimCheck.canonical("create an e--\nproposal form", true)).isEqualTo("create an e-proposal form");
		assertThat(VerbatimCheck.canonical("create an e--\nproposal form", false)).isEqualTo("create an e--proposal form");
	}

	@Test
	void aMissingSpaceBetweenTwoWordsIsADifference() {
		// words a faulty extraction joined (reported from a dry run of the master circular): line breaks and repeated
		// spaces don't count, a missing space between two words does
		VerbatimCheck.Document document = document(
				"All prospects or policyholders shall be treated equitably,\nhonestly and fairly at all stages "
						+ "of  their relationship. The insurer shall\nalso pay penal interest.",
				"Filler page");
		for (String joined : new String[] { "treated equitably, honestly and fairlyat all stages",
				"The insurer shallalso pay penal interest." }) {
			assertThat(VerbatimCheck.check(document, joined).status()).as(joined).isEqualTo(VerbatimCheck.Status.not_found);
		}
		assertThat(VerbatimCheck.check(document, "honestly and fairly at all stages of their relationship.").status())
				.isEqualTo(VerbatimCheck.Status.found);
		assertThat(VerbatimCheck.check(document, "The insurer shall also pay penal interest.").status())
				.isEqualTo(VerbatimCheck.Status.found);
	}

	// ---------------- found ----------------

	@Test
	void typedTextIsFoundDespiteTheDocumentsLineBreaksAndHyphenatedWords() {
		VerbatimCheck.Document document = document(
				"14.2. The insurer shall acknowledge the proposal and com-\nmunicate its decision within a\n"
						+ "reasonable period not exceeding 7 days.",
				"15. Free look period");

		VerbatimCheck.Result result = VerbatimCheck.check(document,
				"14.2. The insurer shall acknowledge the proposal and communicate its decision within a reasonable period "
						+ "not exceeding 7 days.");

		assertThat(result).isEqualTo(new VerbatimCheck.Result(Status.found, 1, 1, false, null));
	}

	@Test
	void aWordThatKeepsItsHyphenIsFoundWhenTheHyphenFallsAtALineEnd() {
		VerbatimCheck.Document document = document("documents shall be called for at one time and not on a piece-\n"
				+ "meal basis.");
		assertThat(VerbatimCheck.check(document, "not on a piece-meal basis.").status()).isEqualTo(Status.found);
		assertThat(VerbatimCheck.check(document, "not on a piecemeal basis.").status()).isEqualTo(Status.found);
	}

	@Test
	void aParagraphOverAPageBreakIsFoundAcrossTheRepeatedFooterAndHeader() {
		List<Page> pages = new ArrayList<>();
		for (int n = 1; n <= 6; n++) {
			String body = n == 3 ? "Body of page 3.\n16.1. The policyholder may return the policy within thirty days"
					: n == 4 ? "of receipt and obtain a refund.\nMore of page 4." : "Body of page " + n + ".";
			pages.add(new Page(n, Source.text_layer, "Master Circular\n" + body + "\n" + FOOTER.formatted(n)));
		}

		VerbatimCheck.Result result = VerbatimCheck.check(VerbatimCheck.prepare(pages),
				"16.1. The policyholder may return the policy within thirty days of receipt and obtain a refund.");

		assertThat(result.status()).isEqualTo(Status.found);
		assertThat(result.pageFrom()).isEqualTo(3);
		assertThat(result.pageTo()).isEqualTo(4);
	}

	@Test
	void aBodyLineThatLooksLikeAFooterIsKeptWhenItIsNotAtThePagesEdge() {
		List<Page> pages = new ArrayList<>();
		for (int n = 1; n <= 6; n++) {
			pages.add(new Page(n, Source.text_layer, "Header\nline a\nline b\nline c\n"
					+ (n == 2 ? "2 | Page of the annexure is binding.\n" : "") + "line d\nline e\nline f\n" + FOOTER.formatted(n)));
		}
		assertThat(VerbatimCheck.check(VerbatimCheck.prepare(pages), "line c 2 | Page of the annexure is binding. line d")
				.status()).isEqualTo(Status.found);
	}

	@Test
	void aTextThatOccursTwiceIsTakenOnTheGivenPageAndTheNoteNamesTheOther() {
		String repeated = "Every claim shall be settled within thirty days of the last document.";
		VerbatimCheck.Document document = document("Section 1. " + repeated, "Something else.", "Section 2. " + repeated);

		VerbatimCheck.Result onGivenPage = VerbatimCheck.check(document, repeated, 3);
		assertThat(onGivenPage.pageFrom()).isEqualTo(3);
		assertThat(onGivenPage.note()).isEqualTo("The same text is also on page 1.");

		VerbatimCheck.Result noPage = VerbatimCheck.check(document, repeated);
		assertThat(noPage.pageFrom()).isEqualTo(1);
		assertThat(noPage.note()).isEqualTo("The same text is also on page 3.");

		VerbatimCheck.Result otherPage = VerbatimCheck.check(document, repeated, 2);
		assertThat(otherPage.pageFrom()).as("not on the given page: the first occurrence").isEqualTo(1);
	}

	@Test
	void foundOnAnOcrPageSaysSo() {
		VerbatimCheck.Document document = VerbatimCheck.prepare(List.of(
				new Page(1, Source.ocr_layer, "17. Grievance redressal shall be free of charge.")));
		VerbatimCheck.Result result = VerbatimCheck.check(document, "17. Grievance redressal shall be free of charge.");
		assertThat(result.status()).isEqualTo(Status.found);
		assertThat(result.ocr()).isTrue();
	}

	// ---------------- not found / not checked ----------------

	@Test
	void aChangedFigureIsNotFoundAndTheNoteSaysWhereTheWordingParts() {
		VerbatimCheck.Document document = document("Intro.", "12.3. The decision shall be communicated within 7 days of "
				+ "receipt of the proposal.");

		VerbatimCheck.Result result = VerbatimCheck.check(document,
				"12.3. The decision shall be communicated within 15 days of receipt of the proposal.");

		assertThat(result.status()).isEqualTo(Status.not_found);
		assertThat(result.pageFrom()).isEqualTo(2);
		assertThat(result.note()).contains("match page 2").contains("the item says \"15 days of receipt")
				.contains("the document says \"7 days of receipt").doesNotContain("OCR");
	}

	@Test
	void punctuationCountsAndAnOcrPageAddsAHint() {
		VerbatimCheck.Document document = VerbatimCheck.prepare(List.of(new Page(1, Source.ocr_layer,
				"CHAPTER 111 PROPOSAL FOR SALE OF INSURANCE POLICIES 8. Matters to be included")));
		VerbatimCheck.Result result = VerbatimCheck.check(document,
				"CHAPTER 111 PROPOSAL FOR SALE OF INSURANCE POLICIES; 8. Matters to be included");
		assertThat(result.status()).isEqualTo(Status.not_found);
		assertThat(result.ocr()).isTrue();
		assertThat(result.note()).contains("OCR").contains("page image");
	}

	@Test
	void textUnrelatedToTheDocumentIsNotFoundWithoutAPage() {
		VerbatimCheck.Result result = VerbatimCheck.check(document("Something else entirely."),
				"A requirement this document never had.");
		assertThat(result.status()).isEqualTo(Status.not_found);
		assertThat(result.pageFrom()).isNull();
		assertThat(result.note()).contains("not even its beginning");
	}

	@Test
	void aDocumentWithoutTextCantBeChecked() {
		VerbatimCheck.Result result = VerbatimCheck.check(VerbatimCheck.prepare(List.of(new Page(1, Source.none, ""))),
				"Anything.");
		assertThat(result.status()).isEqualTo(Status.not_checked);
		assertThat(result.note()).contains("by eye");
		assertThat(VerbatimCheck.check(VerbatimCheck.prepare(List.of()), "x").status()).isEqualTo(Status.not_checked);
	}

	private static VerbatimCheck.Document document(String... pageTexts) {
		List<Page> pages = new ArrayList<>();
		for (int i = 0; i < pageTexts.length; i++) {
			pages.add(new Page(i + 1, Source.text_layer, pageTexts[i]));
		}
		return VerbatimCheck.prepare(pages);
	}
}
