package com.regbridge.core.common.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import org.junit.jupiter.api.Test;

class DevAuthUserIdResolverTest {

	private static final String VALID = "17708d35-ebe2-5b24-afac-8dc575a1db47";

	@Test
	void disabledRefusesEvenAValidHeader() {
		DevAuthUserIdResolver resolver = new DevAuthUserIdResolver(false);

		assertThatThrownBy(() -> resolver.resolve(VALID))
				.isInstanceOf(DevAuthDisabledException.class)
				.hasMessageContaining("regbridge.dev-auth.enabled=false");
	}

	@Test
	void enabledReturnsTheUserId() {
		assertThat(new DevAuthUserIdResolver(true).resolve(" " + VALID + " "))
				.isEqualTo(UUID.fromString(VALID));
	}

	@Test
	void enabledWithoutHeaderIs400() {
		DevAuthUserIdResolver resolver = new DevAuthUserIdResolver(true);

		assertThatThrownBy(() -> resolver.resolve(null)).isInstanceOf(InvalidInputException.class)
				.hasMessageContaining("is required");
		assertThatThrownBy(() -> resolver.resolve("  ")).isInstanceOf(InvalidInputException.class);
	}

	@Test
	void enabledWithMalformedHeaderIs400() {
		assertThatThrownBy(() -> new DevAuthUserIdResolver(true).resolve("not-a-uuid"))
				.isInstanceOf(InvalidInputException.class)
				.hasMessageContaining("must be a UUID");
	}
}
