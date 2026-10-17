package com.regbridge.core.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Password rules: length, not composition (NIST SP 800-63B): 12 to 64 characters, at most 72 bytes in UTF-8
 * (BCrypt ignores anything longer), not only spaces, not the email, and never the documented demo password.
 * Temporary passwords (admin create and reset) are 20 random characters, shown once.
 */
public final class PasswordPolicy {

	public static final int MIN_LENGTH = 12;
	public static final int MAX_LENGTH = 64;
	static final int MAX_BYTES = 72;

	/** Published in CLAUDE.md and the seed for the synthetic people; never accepted as anyone's new password. */
	static final String DEMO_PASSWORD = "RegBridge-Demo-2026";

	/** No look-alikes (0/O, 1/l/I). */
	private static final String TEMPORARY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
	static final int TEMPORARY_LENGTH = 20;

	private static final SecureRandom RANDOM = new SecureRandom();

	private PasswordPolicy() {
	}

	/** The reason the password is refused, or null if it is accepted. */
	public static String problem(String password, String email) {
		if (password == null || password.isBlank()) {
			return "The new password is required.";
		}
		int length = password.codePointCount(0, password.length());
		if (length < MIN_LENGTH || length > MAX_LENGTH) {
			return "The new password must have %d to %d characters; it has %d.".formatted(MIN_LENGTH, MAX_LENGTH, length);
		}
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			return "The new password is longer than %d bytes in UTF-8; use fewer non-ASCII characters.".formatted(MAX_BYTES);
		}
		if (email != null && password.strip().equalsIgnoreCase(email.strip())) {
			return "The new password must not be your email.";
		}
		if (password.equals(DEMO_PASSWORD)) {
			return "The new password must not be the published demo password.";
		}
		return null;
	}

	public static String temporaryPassword() {
		StringBuilder password = new StringBuilder(TEMPORARY_LENGTH);
		for (int i = 0; i < TEMPORARY_LENGTH; i++) {
			password.append(TEMPORARY_ALPHABET.charAt(RANDOM.nextInt(TEMPORARY_ALPHABET.length())));
		}
		return password.toString();
	}
}
