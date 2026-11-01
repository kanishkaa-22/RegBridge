package com.regbridge.core.imports;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.regbridge.core.requirement.ContextPiece;

/**
 * Is an import item's text really in its document? Pure logic over the document's extracted pages (DocumentText).
 * <p>
 * Differences that are layout, not wording, are ignored: line breaks and runs of spaces (as one space), a word split by
 * a hyphen at a line end ("com-" / "municated": tried both as "communicated" and as "com-municated", since some words
 * keep their hyphen, e.g. "piece-meal"), typographic ligatures (the single character "fi" as f + i), and the lines a
 * document repeats at the top or bottom of its pages (headers, footers, page numbers), which would otherwise interrupt
 * a paragraph that runs over a page break. Every other character counts, so a changed figure, word or punctuation mark
 * is "not found"; the result then says where the closest passage is and where it starts to differ.
 */
public final class VerbatimCheck {

	/** What the check found for one item (import_item.verbatim_status, V12). */
	public enum Status {
		/** The text is in the document, on pageFrom..pageTo. */
		found,
		/** The document's text doesn't contain it: a reviewer compares it with the page and signs it off, or fixes it. */
		not_found,
		/** The document has no text to compare with (HTML, a PDF that forbids extracting, a scan without OCR). */
		not_checked
	}

	/**
	 * @param ocr the page found or nearest has OCR text (recognition errors are possible: compare with the page image)
	 * @param note for not_found and not_checked: what a reviewer should know, in plain words
	 */
	public record Result(Status status, Integer pageFrom, Integer pageTo, boolean ocr, String note) {
	}

	/** Any run of whitespace, including no-break spaces, which PDFs use between words. */
	static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0\\u2007\\u202F]+");
	/**
	 * A hyphen ending a line, directly after a letter (or after a letter and a hyphen: "e--" / "proposal", a word
	 * processor's line break inside "e-proposal"), before the next line's first letter.
	 */
	static final Pattern LINE_END_HYPHEN = Pattern.compile("(?<=\\p{L}-?)-[ \\t]*\\R[ \\t]*(?=\\p{L})");
	/** Digits, so "142 | Page" and "143 | Page" are the same repeated footer. */
	static final Pattern DIGITS = Pattern.compile("\\d+");

	/** Ligatures (U+FB00..U+FB06) and what they stand for; built from code points, never typed. */
	private static final Map<String, String> LIGATURES = Map.of(
			String.valueOf((char) 0xFB00), "ff", String.valueOf((char) 0xFB01), "fi", String.valueOf((char) 0xFB02), "fl",
			String.valueOf((char) 0xFB03), "ffi", String.valueOf((char) 0xFB04), "ffl", String.valueOf((char) 0xFB05), "st",
			String.valueOf((char) 0xFB06), "st");

	/** Lines checked for repetition: the first and last few of each page. */
	private static final int EDGE_LINES = 3;
	/** The shortest prefix worth reporting as "the closest passage". */
	private static final int MIN_PREFIX = 20;
	private static final int CONTEXT = 40;

	private VerbatimCheck() {
	}

	/** A document prepared once for checking many items. */
	public static final class Document {

		private final List<Integer> pageNumbers = new ArrayList<>();
		private final List<Boolean> ocr = new ArrayList<>();
		private final List<Integer> starts = new ArrayList<>();
		private final String joined;
		private final String hyphensKept;
		private final List<Integer> keptStarts = new ArrayList<>();

		Document(List<DocumentText.Page> pages) {
			Set<String> repeated = repeatedEdgeLines(pages);
			StringBuilder joinedText = new StringBuilder();
			StringBuilder keptText = new StringBuilder();
			for (DocumentText.Page page : pages) {
				if (page.source() == DocumentText.Source.none) {
					continue;
				}
				String body = withoutLines(page.text(), repeated);
				pageNumbers.add(page.number());
				ocr.add(page.source() == DocumentText.Source.ocr_layer);
				starts.add(joinedText.length());
				keptStarts.add(keptText.length());
				joinedText.append(canonical(body, true)).append(' ');
				keptText.append(canonical(body, false)).append(' ');
			}
			joined = joinedText.toString();
			hyphensKept = keptText.toString();
		}

		boolean hasText() {
			return !pageNumbers.isEmpty();
		}

		private int pageIndexAt(List<Integer> pageStarts, int offset) {
			int index = 0;
			while (index + 1 < pageStarts.size() && pageStarts.get(index + 1) <= offset) {
				index++;
			}
			return index;
		}
	}

	public static Document prepare(List<DocumentText.Page> pages) {
		return new Document(pages);
	}

	/** Checks one item's text against a prepared document (no page given: the first occurrence counts). */
	public static Result check(Document document, String itemText) {
		return check(document, itemText, null);
	}

	/**
	 * Checks an item's text, then each piece of its context (V15), all against the same document: context is shown as
	 * the regulator's words, so it must be printed there too. Text found but a piece not: not_found (the confirming
	 * reviewer signs it off), with a note naming the piece; the page then stays the maker's (the note says where the
	 * text is).
	 */
	public static Result check(Document document, String itemText, Integer page, List<ContextPiece> context) {
		Result text = check(document, itemText, page);
		if (text.status() != Status.found || context == null || context.isEmpty()) {
			return text;
		}
		for (ContextPiece piece : context) {
			Result result = check(document, piece.text(), text.pageFrom());
			if (result.status() != Status.found) {
				return new Result(Status.not_found, null, null, text.ocr() || result.ocr(),
						"The section's text is on page %d, but its context piece %s (%s) is not: %s".formatted(
								text.pageFrom(), piece.label(), piece.kind().name().replace('_', ' '), result.note()));
			}
		}
		return text;
	}

	/**
	 * Checks one item's text against a prepared document. A text that occurs more than once (a bilingual circular can
	 * repeat a paragraph in two sections) is taken where it starts on the given page, if it does there, else at its
	 * first occurrence; the note names the other pages it is on.
	 */
	public static Result check(Document document, String itemText, Integer page) {
		if (!document.hasText()) {
			return new Result(Status.not_checked, null, null, false,
					"The document has no extracted text to compare with: compare the item with the page by eye.");
		}
		String joined = canonical(itemText, true);
		String kept = canonical(itemText, false);
		for (boolean hyphensJoined : new boolean[] { true, false }) {
			String haystack = hyphensJoined ? document.joined : document.hyphensKept;
			List<Integer> starts = hyphensJoined ? document.starts : document.keptStarts;
			for (String needle : hyphensJoined ? List.of(joined) : List.of(kept, joined)) {
				if (needle.isEmpty() || haystack.indexOf(needle) < 0) {
					continue;
				}
				List<Integer> occurrences = new ArrayList<>();
				for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + 1)) {
					occurrences.add(at);
				}
				int chosen = occurrences.stream()
						.filter(at -> document.pageNumbers.get(document.pageIndexAt(starts, at)).equals(page))
						.findFirst().orElse(occurrences.getFirst());
				int from = document.pageIndexAt(starts, chosen);
				int to = document.pageIndexAt(starts, chosen + needle.length() - 1);
				List<Integer> elsewhere = occurrences.stream().filter(at -> at != chosen)
						.map(at -> document.pageNumbers.get(document.pageIndexAt(starts, at))).distinct().toList();
				return new Result(Status.found, document.pageNumbers.get(from), document.pageNumbers.get(to),
						document.ocr.subList(from, to + 1).contains(true), elsewhere.isEmpty() ? null
								: "The same text is also on page" + (elsewhere.size() == 1 ? " " : "s ")
										+ String.join(", ", elsewhere.stream().map(String::valueOf).toList()) + ".");
			}
		}
		return closest(document, joined);
	}

	/** Not found: where the longest beginning of the item is, and where the wording parts. */
	private static Result closest(Document document, String needle) {
		int low = 0;
		int high = needle.length();
		int at = -1;
		while (low < high) {
			int mid = (low + high + 1) / 2;
			int found = document.joined.indexOf(needle.substring(0, mid));
			if (found >= 0) {
				low = mid;
				at = found;
			}
			else {
				high = mid - 1;
			}
		}
		if (low < MIN_PREFIX || at < 0) {
			return new Result(Status.not_found, null, null, false,
					"Not in the document's text, not even its beginning: check the section and the document.");
		}
		int index = document.pageIndexAt(document.starts, at);
		boolean ocrPage = document.ocr.get(index);
		// show the differing word whole ("15 days" against "14 days", not "5 days" against "4 days")
		int wordStart = low;
		while (wordStart > 0 && needle.charAt(wordStart - 1) != ' ') {
			wordStart--;
		}
		String itemSays = excerpt(needle, wordStart);
		String documentSays = excerpt(document.joined, at + wordStart);
		return new Result(Status.not_found, document.pageNumbers.get(index), document.pageNumbers.get(index), ocrPage,
				"The first %d characters match page %d; then the item says \"%s\" where the document says \"%s\".%s"
						.formatted(low, document.pageNumbers.get(index), itemSays, documentSays,
								ocrPage ? " The page's text is OCR and may itself be wrong: compare with the page image." : ""));
	}

	private static String excerpt(String text, int from) {
		String part = text.substring(from, Math.min(text.length(), from + CONTEXT)).strip();
		return text.length() > from + CONTEXT ? part + "..." : part.isEmpty() ? "(the end)" : part;
	}

	/** One comparable form: NFC, ligatures spelled out, line-end hyphens joined or kept, whitespace as one space. */
	static String canonical(String text, boolean joinHyphens) {
		String value = Normalizer.normalize(text, Normalizer.Form.NFC);
		for (Map.Entry<String, String> ligature : LIGATURES.entrySet()) {
			value = value.replace(ligature.getKey(), ligature.getValue());
		}
		value = LINE_END_HYPHEN.matcher(value).replaceAll(joinHyphens ? "" : "-");
		return WHITESPACE.matcher(value).replaceAll(" ").strip();
	}

	/** Lines at the top or bottom of at least 3 pages and of at least a third of them (digits ignored). */
	static Set<String> repeatedEdgeLines(List<DocumentText.Page> pages) {
		Map<String, Integer> count = new HashMap<>();
		int withText = 0;
		for (DocumentText.Page page : pages) {
			if (page.source() == DocumentText.Source.none) {
				continue;
			}
			withText++;
			Set<String> seen = new HashSet<>();
			List<String> lines = page.text().lines().map(VerbatimCheck::lineKey).filter(key -> !key.isEmpty()).toList();
			for (int i = 0; i < lines.size(); i++) {
				if ((i < EDGE_LINES || i >= lines.size() - EDGE_LINES) && seen.add(lines.get(i))) {
					count.merge(lines.get(i), 1, Integer::sum);
				}
			}
		}
		int needed = Math.max(3, (withText + 2) / 3);
		Set<String> repeated = new HashSet<>();
		count.forEach((key, pagesWithIt) -> {
			if (pagesWithIt >= needed) {
				repeated.add(key);
			}
		});
		return repeated;
	}

	static String lineKey(String line) {
		return DIGITS.matcher(WHITESPACE.matcher(line).replaceAll(" ").strip()).replaceAll("#");
	}

	/** The page without its repeated header and footer lines (only among its first and last lines with text). */
	private static String withoutLines(String text, Set<String> repeated) {
		if (repeated.isEmpty()) {
			return text;
		}
		List<String> lines = text.lines().toList();
		List<Integer> withText = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			if (!lineKey(lines.get(i)).isEmpty()) {
				withText.add(i);
			}
		}
		Set<Integer> edges = new HashSet<>();
		for (int n = 0; n < withText.size(); n++) {
			if (n < EDGE_LINES || n >= withText.size() - EDGE_LINES) {
				edges.add(withText.get(n));
			}
		}
		StringBuilder kept = new StringBuilder();
		for (int i = 0; i < lines.size(); i++) {
			if (!(edges.contains(i) && repeated.contains(lineKey(lines.get(i))))) {
				kept.append(lines.get(i)).append('\n');
			}
		}
		return kept.toString();
	}
}
