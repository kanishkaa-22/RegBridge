package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** The app refuses to start while any regbridge.dev-auth setting is present, whatever its value or source. */
class DevAuthRemovedGuardTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(DevAuthRemovedGuard.class);

	@Test
	void startsWithoutTheSetting() {
		runner.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void refusesToStartWithDevAuthEnabled() {
		runner.withPropertyValues("regbridge.dev-auth.enabled=true").run(context -> assertThat(context).hasFailed()
				.getFailure().rootCause().hasMessageContaining("dev auth (X-User-Id) has been removed"));
	}

	@Test
	void refusesToStartEvenWithDevAuthDisabled() {
		runner.withPropertyValues("regbridge.dev-auth.enabled=false").run(context -> assertThat(context).hasFailed());
	}

	@Test
	void refusesTheEnvironmentVariableForm() {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
						Map.of("REGBRIDGE_DEVAUTH_ENABLED", "true")));
		assertThatThrownBy(() -> DevAuthRemovedGuard.check(environment)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void refusesAValueForThePrefixItself() {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of("regbridge.dev-auth", "on")));
		assertThatThrownBy(() -> DevAuthRemovedGuard.check(environment)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void otherRegbridgeSettingsAreFine() {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("test",
				Map.of("regbridge.security.max-failed-logins", "5", "regbridge.dev-authx", "1")));
		assertThatCode(() -> DevAuthRemovedGuard.check(environment)).doesNotThrowAnyException();
	}
}
