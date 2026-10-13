package com.regbridge.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Guards the sources against two mistakes that have happened more than once (CLAUDE.md "Coding rules"):
 * <ul>
 * <li>Invisible or control characters in a file, e.g. a raw byte-order mark where a backslash-u escape was
 * meant, zero-width or non-breaking spaces. They compile, but nobody can see them.</li>
 * <li>A single-backslash \s inside a Java string: Java reads it as a space, not as the regex class for
 * whitespace (the regex needs two backslashes in the source).</li>
 * </ul>
 * Scans every text file under src/main and src/test and fails with file, line and column. The characters
 * are written as numeric code points, so this file can't contain what it looks for. A string that really
 * needs one of these characters builds it from its code point, e.g. (char) 0xFEFF.
 */
class SourceHygieneTest {

	private static final List<Path> ROOTS = List.of(Path.of("src", "main"), Path.of("src", "test"));
	private static final Set<String> TEXT_EXTENSIONS = Set.of("java", "sql", "yml", "yaml", "properties", "xml", "json",
			"md", "txt");

	/** Invisible or confusable characters, with a name for the message. */
	private static final Map<Integer, String> INVISIBLE = Map.ofEntries(
			Map.entry(0x00A0, "no-break space"), Map.entry(0x00AD, "soft hyphen"),
			Map.entry(0x2007, "figure space"), Map.entry(0x202F, "narrow no-break space"),
			Map.entry(0x200B, "zero-width space"), Map.entry(0x200C, "zero-width non-joiner"),
			Map.entry(0x200D, "zero-width joiner"), Map.entry(0x2060, "word joiner"),
			Map.entry(0xFEFF, "byte-order mark / zero-width no-break space"),
			Map.entry(0x2028, "line separator"), Map.entry(0x2029, "paragraph separator"),
			Map.entry(0x202A, "bidi embedding"), Map.entry(0x202B, "bidi embedding"),
			Map.entry(0x202C, "bidi pop"), Map.entry(0x202D, "bidi override"), Map.entry(0x202E, "bidi override"),
			Map.entry(0x2066, "bidi isolate"), Map.entry(0x2067, "bidi isolate"), Map.entry(0x2068, "bidi isolate"),
			Map.entry(0x2069, "bidi isolate pop"));

	@Test
	void sourcesHaveNoInvisibleCharactersAndNoSingleBackslashSInJavaStrings() throws IOException {
		List<String> problems = new ArrayList<>();
		int files = 0;
		for (Path root : ROOTS) {
			assertThat(root).as("run from core/").isDirectory();
			try (Stream<Path> paths = Files.walk(root)) {
				for (Path file : paths.filter(Files::isRegularFile).filter(SourceHygieneTest::isText).toList()) {
					files++;
					problems.addAll(problems(file.toString().replace('\\', '/'), Files.readAllBytes(file)));
				}
			}
		}
		assertThat(files).as("files scanned").isGreaterThan(100);
		assertThat(problems).as("invisible characters or single-backslash \\s escapes").isEmpty();
	}

	// ---------------- the scanner checks itself ----------------

	@Test
	void findsInvisibleAndControlCharactersWithLineAndColumn() {
		String text = "class A {\n\tString s = \"a" + (char) 0x200B + "b\";\n" + (char) 0xFEFF + "}" + (char) 0x00A0 + "\n";

		assertThat(problems("A.java", text)).containsExactly(
				"A.java:2:15 U+200B zero-width space",
				"A.java:3:1 U+FEFF byte-order mark / zero-width no-break space",
				"A.java:3:3 U+00A0 no-break space");
		assertThat(problems("a.sql", "select 1;" + (char) 0x0007 + "\n")).containsExactly("a.sql:1:10 U+0007 control character");
		assertThat(problems("a.yml", "a:\tb\r\nc: d\n")).isEmpty();   // tab, CR and LF are fine
	}

	@Test
	void findsSingleBackslashSOnlyInsideJavaStrings() {
		String bs = "\\";
		String code = String.join("\n",
				"// psql's " + bs + "set in a comment is fine",
				"/* " + bs + "set " + bs + "s here too */",
				"Pattern a = Pattern.compile(\"" + bs + bs + "s+\");     // correct: two backslashes",
				"Pattern b = Pattern.compile(\"" + bs + "s+\");          // wrong: a space",
				"String c = \"" + bs + bs + bs + "s\";                     // backslash, then wrong escape",
				"char d = '" + bs + "s';",
				"String e = \"\"\"",
				"    text " + bs + "s",
				"    \"\"\";");

		assertThat(problems("B.java", code)).containsExactly(
				"B.java:4:30 \\s escape in a Java string (a space, not regex whitespace; write \\\\s)",
				"B.java:5:15 \\s escape in a Java string (a space, not regex whitespace; write \\\\s)",
				"B.java:6:11 \\s escape in a Java string (a space, not regex whitespace; write \\\\s)",
				"B.java:8:10 \\s escape in a Java string (a space, not regex whitespace; write \\\\s)");
		assertThat(problems("b.sql", "select regexp_replace(x, '" + bs + "s+', ' ')")).isEmpty();   // SQL: correct as is
	}

	@Test
	void aFileThatIsNotUtf8IsAProblem() {
		assertThat(problems("C.java", new byte[] {'a', (byte) 0xC3, '(', '\n'}))
				.containsExactly("C.java: not valid UTF-8");
	}

	// ---------------- the scanner ----------------

	static List<String> problems(String name, byte[] bytes) {
		String text;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes)).toString();
		}
		catch (CharacterCodingException ex) {
			return List.of(name + ": not valid UTF-8");
		}
		return problems(name, text);
	}

	static List<String> problems(String name, String text) {
		List<String> problems = new ArrayList<>();
		String[] lines = text.split("\n", -1);
		for (int n = 0; n < lines.length; n++) {
			String line = lines[n];
			for (int i = 0; i < line.length(); i++) {
				int cp = line.charAt(i);
				String what = INVISIBLE.get(cp);
				if (what == null && ((cp < 0x20 && cp != '\t' && cp != '\r') || (cp >= 0x7F && cp <= 0x9F))) {
					what = "control character";
				}
				if (what != null) {
					problems.add("%s:%d:%d U+%04X %s".formatted(name, n + 1, i + 1, cp, what));
				}
			}
		}
		if (name.endsWith(".java")) {
			problems.addAll(singleBackslashS(name, lines));
		}
		return problems;
	}

	/** A small lexer: comments are skipped; inside "...", '...' and text blocks, an escape \s is reported. */
	private static List<String> singleBackslashS(String name, String[] lines) {
		List<String> problems = new ArrayList<>();
		boolean blockComment = false;
		boolean textBlock = false;
		for (int n = 0; n < lines.length; n++) {
			String line = lines[n];
			char quote = 0;   // '"' or '\'' while inside a one-line literal
			int i = 0;
			while (i < line.length()) {
				char c = line.charAt(i);
				if (blockComment) {
					if (line.startsWith("*/", i)) {
						blockComment = false;
						i += 2;
						continue;
					}
					i++;
				}
				else if (textBlock || quote != 0) {
					if (c == '\\' && i + 1 < line.length()) {
						if (line.charAt(i + 1) == 's') {
							problems.add("%s:%d:%d \\s escape in a Java string (a space, not regex whitespace; write \\\\s)"
									.formatted(name, n + 1, i + 1));
						}
						i += 2;
						continue;
					}
					if (textBlock && line.startsWith("\"\"\"", i)) {
						textBlock = false;
						i += 3;
						continue;
					}
					if (!textBlock && c == quote) {
						quote = 0;
					}
					i++;
				}
				else if (line.startsWith("//", i)) {
					break;
				}
				else if (line.startsWith("/*", i)) {
					blockComment = true;
					i += 2;
				}
				else if (line.startsWith("\"\"\"", i)) {
					textBlock = true;
					i += 3;
				}
				else {
					if (c == '"' || c == '\'') {
						quote = c;
					}
					i++;
				}
			}
		}
		return problems;
	}

	private static boolean isText(Path file) {
		String name = file.getFileName().toString();
		int dot = name.lastIndexOf('.');
		return dot > 0 && TEXT_EXTENSIONS.contains(name.substring(dot + 1));
	}
}
