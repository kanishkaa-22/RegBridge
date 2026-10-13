package com.regbridge.core.impact;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Collectors;

import com.regbridge.core.impact.WordDiff.Op;
import com.regbridge.core.impact.WordDiff.Segment;
import org.junit.jupiter.api.Test;

/** Word-level diff, no Spring. Every case also checks that both texts can be rebuilt exactly. */
class WordDiffTest {

	private static final String OLD_11_3 = "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance "
			+ "within fifteen days of its receipt.";
	private static final String NEW_11_3 = "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance "
			+ "within fourteen days of its receipt and, where the grievance is rejected in whole or in part, shall "
			+ "inform the complainant of the reasons together with the details of the further escalation available.";

	@Test
	void seedRegulation113ShowsTheChangedNumberAndTheAddedClause() {
		List<Segment> diff = WordDiff.diff(OLD_11_3, NEW_11_3);

		assertThat(diff).containsExactly(
				new Segment(Op.equal, "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance within "),
				new Segment(Op.delete, "fifteen"),
				new Segment(Op.insert, "fourteen"),
				new Segment(Op.equal, " days of its receipt"),
				new Segment(Op.insert, " and, where the grievance is rejected in whole or in part, shall inform the "
						+ "complainant of the reasons together with the details of the further escalation available"),
				new Segment(Op.equal, "."));
		assertRebuilds(OLD_11_3, NEW_11_3, diff);
	}

	@Test
	void identicalTextsAreOneEqualSegment() {
		assertThat(WordDiff.diff(OLD_11_3, OLD_11_3)).containsExactly(new Segment(Op.equal, OLD_11_3));
	}

	@Test
	void emptySidesAreOneInsertOrOneDelete() {
		assertThat(WordDiff.diff("", "New rule.")).containsExactly(new Segment(Op.insert, "New rule."));
		assertThat(WordDiff.diff("Old rule.", null)).containsExactly(new Segment(Op.delete, "Old rule."));
		assertThat(WordDiff.diff(null, null)).isEmpty();
	}

	@Test
	void whitespaceBetweenTwoChangesIsFoldedIntoOneChange() {
		List<Segment> diff = WordDiff.diff("within thirty calendar days", "within forty five days");

		assertThat(diff).containsExactly(
				new Segment(Op.equal, "within "),
				new Segment(Op.delete, "thirty calendar"),
				new Segment(Op.insert, "forty five"),
				new Segment(Op.equal, " days"));
		assertRebuilds("within thirty calendar days", "within forty five days", diff);
	}

	@Test
	void hyphenatedWordsPunctuationAndOtherScriptsAreTokens() {
		String before = "The short-period scale applies; बीमा अवधि 12 महीने.";
		String after = "The short-period scale applies, बीमा अवधि 24 महीने.";

		List<Segment> diff = WordDiff.diff(before, after);

		assertThat(diff).containsExactly(
				new Segment(Op.equal, "The short-period scale applies"),
				new Segment(Op.delete, ";"),
				new Segment(Op.insert, ","),
				new Segment(Op.equal, " बीमा अवधि "),
				new Segment(Op.delete, "12"),
				new Segment(Op.insert, "24"),
				new Segment(Op.equal, " महीने."));
		assertRebuilds(before, after, diff);
	}

	@Test
	void apostrophesAndHyphensStayInsideAWord() {
		List<Segment> diff = WordDiff.diff("the insurer's short-period scale", "the insurer’s long-period scale");

		assertThat(diff).containsExactly(
				new Segment(Op.equal, "the "),
				new Segment(Op.delete, "insurer's short-period"),
				new Segment(Op.insert, "insurer’s long-period"),
				new Segment(Op.equal, " scale"));
	}

	@Test
	void leadingTrailingAndRepeatedWhitespaceAreKeptExactly() {
		String before = "  Settle   within thirty days.\n";
		String after = "Settle within thirty days. \n\n";

		assertRebuilds(before, after, WordDiff.diff(before, after));
	}

	@Test
	void veryLongTextsFallBackToOneDeleteAndOneInsert() {
		String before = "word ".repeat(600);   // 1200 tokens each: 1.44 million pairs, above the limit
		String after = "term ".repeat(600);

		List<Segment> diff = WordDiff.diff(before, after);

		assertThat(diff).containsExactly(new Segment(Op.delete, before), new Segment(Op.insert, after));
	}

	private static void assertRebuilds(String before, String after, List<Segment> diff) {
		assertThat(diff.stream().filter(s -> s.op() != Op.insert).map(Segment::text).collect(Collectors.joining()))
				.as("equal + delete = old text").isEqualTo(before);
		assertThat(diff.stream().filter(s -> s.op() != Op.delete).map(Segment::text).collect(Collectors.joining()))
				.as("equal + insert = new text").isEqualTo(after);
		for (int k = 1; k < diff.size(); k++) {
			boolean twoEqualInARow = diff.get(k).op() == Op.equal && diff.get(k - 1).op() == Op.equal;
			assertThat(twoEqualInARow).as("no two equal segments in a row").isFalse();
		}
	}
}
