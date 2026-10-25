package com.regbridge.core.environment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.ZoneId;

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

	@Test
	void theRealInstanceRunsOnlyInUtc() {
		assertThatCode(() -> EnvironmentGuard.checkZone(EnvironmentKind.real, ZoneId.of("UTC")))
				.doesNotThrowAnyException();
		assertThatCode(() -> EnvironmentGuard.checkZone(EnvironmentKind.real, ZoneId.of("Z")))
				.doesNotThrowAnyException();
		assertThatIllegalStateException()
				.isThrownBy(() -> EnvironmentGuard.checkZone(EnvironmentKind.real, ZoneId.of("Asia/Calcutta")))
				.withMessageContaining("Asia/Calcutta").withMessageContaining("-Duser.timezone=UTC");
		assertThatIllegalStateException()
				.isThrownBy(() -> EnvironmentGuard.checkZone(EnvironmentKind.real, ZoneId.of("Asia/Kolkata")));
	}

	@Test
	void theSyntheticInstanceKeepsWhateverZoneItHas() {
		assertThatCode(() -> EnvironmentGuard.checkZone(EnvironmentKind.synthetic, ZoneId.of("Asia/Calcutta")))
				.doesNotThrowAnyException();
	}
}
