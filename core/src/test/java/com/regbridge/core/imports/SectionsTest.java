package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The whitespace regex behind section labels, section keys and wording comparison. No Spring. */
class SectionsTest {

	@Test
	void normalizeCollapsesEveryKindOfAsciiWhitespaceAndTrims() {
		assertThat(Sections.normalize("  Regulation \t 11(3)\r\n")).isEqualTo("Regulation 11(3)");
		assertThat(Sections.normalize("Para\n\n4.1")).isEqualTo("Para 4.1");
		assertThat(Sections.normalize("Regulation 11(3)")).isEqualTo("Regulation 11(3)");   // already normal: unchanged
	}

	@Test
	void keyAlsoIgnoresCase() {
		assertThat(Sections.key("REGULATION  11(3)")).isEqualTo(Sections.key("regulation 11(3)")).isEqualTo("regulation 11(3)");
		assertThat(Sections.key("Regulation 11(3)")).isNotEqualTo(Sections.key("Regulation 11(4)"));
	}

	@Test
	void sameWordingIgnoresWhitespaceButNotWordsCaseOrPunctuation() {
		assertThat(Sections.sameWording("within fourteen days.", " within\n  fourteen\tdays. ")).isTrue();
		assertThat(Sections.sameWording("within fourteen days.", "within Fourteen days.")).isFalse();
		assertThat(Sections.sameWording("within fourteen days.", "within fourteen days")).isFalse();
		assertThat(Sections.sameWording("within fourteen days.", "withinfourteen days.")).isFalse();
	}

	@Test
	void aNoBreakSpaceIsNotWhitespaceHereSoTheSourceScanCatchesIt() {
		// Java's \s is ASCII whitespace only: U+00A0 stays, which is why SourceHygieneTest keeps it out of sources
		String withNoBreakSpace = "Regulation" + (char) 0x00A0 + "11(3)";
		assertThat(Sections.normalize(withNoBreakSpace)).isEqualTo(withNoBreakSpace);
	}
}
