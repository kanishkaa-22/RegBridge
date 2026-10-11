package com.regbridge.core.impact;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Word-level diff of two wordings, for reviewers comparing old and new requirement text.
 * <ul>
 * <li>Tokens: words (with inner hyphens or apostrophes, e.g. "short-period"), single punctuation marks,
 * and runs of whitespace; any script (Unicode word characters, so Hindi works too).</li>
 * <li>Longest common subsequence of tokens; a whitespace run between two changes is folded into the
 * change, and each change is shown as one deletion followed by one insertion.</li>
 * <li>Exact: joining equal + delete segments gives the old text, equal + insert the new text.</li>
 * <li>Very long texts (more than {@value #MAX_CELLS} token pairs) fall back to one delete + one insert.</li>
 * </ul>
 */
public final class WordDiff {

	public enum Op {
		equal, delete, insert
	}

	public record Segment(Op op, String text) {
	}

	static final long MAX_CELLS = 1_000_000;

	private static final Pattern TOKEN = Pattern.compile("\\w+(?:['’-]\\w+)*|\\s+|[^\\w\\s]",
			Pattern.UNICODE_CHARACTER_CLASS);

	private WordDiff() {
	}

	public static List<Segment> diff(String oldText, String newText) {
		List<String> a = tokens(oldText == null ? "" : oldText);
		List<String> b = tokens(newText == null ? "" : newText);
		if ((long) a.size() * b.size() > MAX_CELLS) {
			return merge(List.of(new Segment(Op.delete, String.join("", a)), new Segment(Op.insert, String.join("", b))));
		}
		int n = a.size();
		int m = b.size();
		// lcs[i][j] = length of the longest common subsequence of a[i..] and b[j..]
		int[][] lcs = new int[n + 1][m + 1];
		for (int i = n - 1; i >= 0; i--) {
			for (int j = m - 1; j >= 0; j--) {
				lcs[i][j] = a.get(i).equals(b.get(j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
			}
		}
		List<Segment> raw = new ArrayList<>();
		int i = 0;
		int j = 0;
		while (i < n || j < m) {
			if (i < n && j < m && a.get(i).equals(b.get(j))) {
				raw.add(new Segment(Op.equal, a.get(i++)));
				j++;
			}
			else if (j == m || (i < n && lcs[i + 1][j] >= lcs[i][j + 1])) {
				raw.add(new Segment(Op.delete, a.get(i++)));
			}
			else {
				raw.add(new Segment(Op.insert, b.get(j++)));
			}
		}
		return merge(foldWhitespace(raw));
	}

	private static List<String> tokens(String text) {
		List<String> tokens = new ArrayList<>();
		Matcher matcher = TOKEN.matcher(text);
		while (matcher.find()) {
			tokens.add(matcher.group());
		}
		return tokens;
	}

	/** A whitespace-only equal token between two changes becomes part of the change (on both sides). */
	private static List<Segment> foldWhitespace(List<Segment> raw) {
		List<Segment> out = new ArrayList<>();
		for (int k = 0; k < raw.size(); k++) {
			Segment s = raw.get(k);
			if (s.op() == Op.equal && s.text().isBlank() && k > 0 && k < raw.size() - 1
					&& raw.get(k - 1).op() != Op.equal && raw.get(k + 1).op() != Op.equal) {
				out.add(new Segment(Op.delete, s.text()));
				out.add(new Segment(Op.insert, s.text()));
			}
			else {
				out.add(s);
			}
		}
		return out;
	}

	/** Joins neighbouring equal tokens; each run of changes becomes one delete (if any) then one insert (if any). */
	private static List<Segment> merge(List<Segment> segments) {
		List<Segment> out = new ArrayList<>();
		StringBuilder equal = new StringBuilder();
		StringBuilder deleted = new StringBuilder();
		StringBuilder inserted = new StringBuilder();
		for (Segment s : segments) {
			if (s.op() == Op.equal) {
				flushChange(out, deleted, inserted);
				equal.append(s.text());
			}
			else {
				flush(out, Op.equal, equal);
				(s.op() == Op.delete ? deleted : inserted).append(s.text());
			}
		}
		flushChange(out, deleted, inserted);
		flush(out, Op.equal, equal);
		return out;
	}

	private static void flushChange(List<Segment> out, StringBuilder deleted, StringBuilder inserted) {
		flush(out, Op.delete, deleted);
		flush(out, Op.insert, inserted);
	}

	private static void flush(List<Segment> out, Op op, StringBuilder text) {
		if (!text.isEmpty()) {
			out.add(new Segment(op, text.toString()));
			text.setLength(0);
		}
	}
}
