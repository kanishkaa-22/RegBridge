package com.regbridge.core.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The API key format: rbk_&lt;key id&gt;_&lt;secret&gt;. The key id (12 lower-case letters or digits) is public and
 * finds the row; the secret (32 random bytes, base64url without padding = 43 characters) is never stored, only
 * its SHA-256 (hex). A fast hash is enough here: the secret is random (256 bits), not a password someone chose.
 */
public final class ApiKeys {

	public static final String HEADER = "X-API-Key";

	static final Pattern FORMAT = Pattern.compile("^rbk_([a-z0-9]{12})_([A-Za-z0-9_-]{43})$");

	private static final String ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
	private static final SecureRandom RANDOM = new SecureRandom();

	/** A key split into its parts. */
	public record Parsed(String keyId, String secret) {
	}

	/** A new key: the full key (shown once) and what is stored. */
	public record NewKey(String key, String keyId, String secretHash) {
	}

	private ApiKeys() {
	}

	/** null if the value is not in the key format. */
	public static Parsed parse(String value) {
		if (value == null) {
			return null;
		}
		Matcher matcher = FORMAT.matcher(value.strip());
		return matcher.matches() ? new Parsed(matcher.group(1), matcher.group(2)) : null;
	}

	public static String hash(String secret) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Constant-time comparison of two hex hashes. */
	public static boolean sameHash(String a, String b) {
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
	}

	public static NewKey generate() {
		StringBuilder keyId = new StringBuilder(12);
		for (int i = 0; i < 12; i++) {
			keyId.append(ID_ALPHABET.charAt(RANDOM.nextInt(ID_ALPHABET.length())));
		}
		byte[] secretBytes = new byte[32];
		RANDOM.nextBytes(secretBytes);
		String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
		return new NewKey("rbk_" + keyId + "_" + secret, keyId.toString(), hash(secret));
	}
}
