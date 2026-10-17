package com.regbridge.core.security;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Console tool for the first real admin: reads a password twice (not echoed when a console is available), checks
 * PasswordPolicy, and prints its BCrypt hash (cost 12) for the bootstrap INSERT in CLAUDE.md. The password itself
 * is never printed or written anywhere. Run from core/:
 * <pre>
 * .\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.security.HashPassword"
 * </pre>
 */
public final class HashPassword {

	/** One reader for both prompts: a second one would find the input already buffered by the first. */
	private static BufferedReader stdin;

	private HashPassword() {
	}

	public static void main(String[] args) throws IOException {
		String first = read("New admin password: ");
		String second = read("Repeat it: ");
		if (first == null || !first.equals(second)) {
			System.err.println("The two entries differ (or input ended). Nothing printed.");
			System.exit(1);
		}
		String problem = PasswordPolicy.problem(first, null);
		if (problem != null) {
			System.err.println(problem);
			System.exit(1);
		}
		System.out.println(new BCryptPasswordEncoder(12).encode(first));
	}

	private static String read(String prompt) throws IOException {
		Console console = System.console();
		if (console != null) {
			char[] chars = console.readPassword(prompt);
			if (chars == null) {
				return null;
			}
			String value = new String(chars);
			Arrays.fill(chars, ' ');
			return value;
		}
		System.err.print(prompt + "(input is visible: no console) ");
		if (stdin == null) {
			stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
		}
		return stdin.readLine();
	}
}
