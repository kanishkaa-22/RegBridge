package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PasswordPolicyTest {

	@ParameterizedTest
	@ValueSource(strings = { "twelve chars", "correct horse battery staple", "Umlaut-äöü-password" })
	void acceptedPasswords(String password) {
		assertThat(PasswordPolicy.problem(password, "someone@example.in")).isNull();
	}

	@Test
	void lengthIsCountedInCharactersFrom12To64() {
		assertThat(PasswordPolicy.problem("elevenchars", null)).contains("12 to 64").contains("has 11");
		assertThat(PasswordPolicy.problem("a".repeat(12), null)).isNull();
		assertThat(PasswordPolicy.problem("a".repeat(64), null)).isNull();
		assertThat(PasswordPolicy.problem("a".repeat(65), null)).contains("has 65");
		// 12 code points outside the BMP are 24 Java chars and 48 UTF-8 bytes: 12 characters, accepted
		String emoji = new String(Character.toChars(0x1F600)).repeat(12);
		assertThat(PasswordPolicy.problem(emoji, null)).isNull();
		assertThat(PasswordPolicy.problem(new String(Character.toChars(0x1F600)).repeat(11), null)).contains("has 11");
	}

	@Test
	void moreThan72BytesIsRefusedBecauseBcryptWouldIgnoreTheRest() {
		assertThat(PasswordPolicy.problem("ä".repeat(37), null)).contains("72 bytes");   // 74 bytes
		assertThat(PasswordPolicy.problem("ä".repeat(36), null)).isNull();               // 72 bytes
	}

	@Test
	void blankTheEmailAndTheDemoPasswordAreRefused() {
		assertThat(PasswordPolicy.problem(null, null)).contains("required");
		assertThat(PasswordPolicy.problem(" ".repeat(20), null)).contains("required");
		assertThat(PasswordPolicy.problem("Someone@Example.in", "someone@example.in")).contains("email");
		assertThat(PasswordPolicy.problem("RegBridge-Demo-2026", "x@example.in")).contains("demo password");
	}

	@Test
	void temporaryPasswordsAreRandomFromTheUnambiguousAlphabetAndPassThePolicy() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 200; i++) {
			String temporary = PasswordPolicy.temporaryPassword();
			assertThat(temporary).hasSize(PasswordPolicy.TEMPORARY_LENGTH).matches("[A-HJ-NP-Za-km-z2-9]+");
			assertThat(PasswordPolicy.problem(temporary, "x@example.in")).isNull();
			seen.add(temporary);
		}
		assertThat(seen).hasSize(200);
	}
}
