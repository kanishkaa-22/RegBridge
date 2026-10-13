package com.regbridge.core.imports;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Section labels and wording comparison for imports. A section is a label, so it is stored with whitespace
 * collapsed; its key (for matching) is also lower case, as V7's import_item.section_key. Verbatim text is
 * never changed; only the comparison "is this the same wording?" ignores whitespace differences.
 */
final class Sections {

	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private Sections() {
	}

	/** "  Regulation   11(1) " -> "Regulation 11(1)". */
	static String normalize(String section) {
		return WHITESPACE.matcher(section.strip()).replaceAll(" ");
	}

	/** "Regulation 11(1)" and "regulation  11(1)" have the same key. */
	static String key(String section) {
		return normalize(section).toLowerCase(Locale.ROOT);
	}

	/** Same wording, ignoring whitespace (a re-wrapped line is not a new version). */
	static boolean sameWording(String a, String b) {
		return normalize(a).equals(normalize(b));
	}
}
