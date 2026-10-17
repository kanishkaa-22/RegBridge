package com.regbridge.core.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.regbridge.core.common.web.InvalidInputException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UserAdminValidationTest {

	@ParameterizedTest
	@ValueSource(strings = { "a@b.in", "first.last@insurer.co.in", "x+tag@example.com", "UPPER@EXAMPLE.IN" })
	void matchingEmails(String email) {
		assertThat(UserAdminService.EMAIL.matcher(email).matches()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "plain", "@example.in", "a@", "a@b", "a b@c.in", "a@b c.in", "a@@b.in", "a@b.in\t",
			"a@b.", "a\n@b.in" })
	void nonMatchingEmails(String email) {
		assertThat(UserAdminService.EMAIL.matcher(email).matches()).isFalse();
	}

	@Test
	void emailsAreStrippedAndLowerCased() {
		assertThat(UserAdminService.validEmail("  New.User@Example.IN ")).isEqualTo("new.user@example.in");
	}

	@Test
	void badEmailsAndNamesAre400() {
		assertThatThrownBy(() -> UserAdminService.validEmail(null)).isInstanceOf(InvalidInputException.class)
				.hasMessageContaining("required");
		assertThatThrownBy(() -> UserAdminService.validEmail("not-an-email")).isInstanceOf(InvalidInputException.class)
				.hasMessageContaining("must be an email address");
		assertThatThrownBy(() -> UserAdminService.validEmail("a@b.in" + "x".repeat(250)))
				.isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> UserAdminService.validDisplayName(" ")).isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> UserAdminService.validDisplayName("x".repeat(101)))
				.isInstanceOf(InvalidInputException.class);
		assertThat(UserAdminService.validDisplayName("  Reviewer D ")).isEqualTo("Reviewer D");
	}
}
