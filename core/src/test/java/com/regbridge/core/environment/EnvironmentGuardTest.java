package com.regbridge.core.environment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;

/** The start-up guard: an instance runs only on the kind of data it expects. */
class EnvironmentGuardTest {

	@Test
	void theExpectedKindStarts() {
		assertThatCode(() -> EnvironmentGuard.check(EnvironmentKind.synthetic, EnvironmentKind.synthetic))
				.doesNotThrowAnyException();
		assertThatCode(() -> EnvironmentGuard.check(EnvironmentKind.real, EnvironmentKind.real))
				.doesNotThrowAnyException();
	}

	@Test
	void aRealDatabaseUnderASyntheticInstanceIsRefused() {
		assertThatIllegalStateException()
				.isThrownBy(() -> EnvironmentGuard.check(EnvironmentKind.real, EnvironmentKind.synthetic))
				.withMessageContaining("expects synthetic data")
				.withMessageContaining("the database holds real data");
	}

	@Test
	void anUnmarkedOrSyntheticDatabaseUnderARealInstanceIsRefusedWithHowToMarkIt() {
		assertThatIllegalStateException()
				.isThrownBy(() -> EnvironmentGuard.check(EnvironmentKind.synthetic, EnvironmentKind.real))
				.withMessageContaining("expects real data")
				.withMessageContaining("ALTER DATABASE regbridge SET regbridge.data_kind = 'real'");
	}
}
