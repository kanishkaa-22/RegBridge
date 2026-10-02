package com.regbridge.core.testsupport;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Wires the shared container into a Spring test context. Use it through {@link WithPostgres}.
 * <ul>
 * <li>{@code @ServiceConnection}: the datasource points at the container, not at application.yml
 * (no DB_URL / DB_PASSWORD needed).</li>
 * <li>Spring Boot's own Flyway applies V1 + V2, as when the real app starts.</li>
 * <li>A Flyway afterMigrate callback then loads the seed (once per test run).</li>
 * </ul>
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgres() {
		return PostgresTestContainer.get();
	}

	@Bean
	Callback loadSeedAfterMigrate() {
		return new Callback() {

			@Override
			public boolean supports(Event event, Context context) {
				return event == Event.AFTER_MIGRATE;
			}

			@Override
			public boolean canHandleInTransaction(Event event, Context context) {
				return true;
			}

			@Override
			public void handle(Event event, Context context) {
				PostgresTestContainer.loadSeedOnce();
			}

			@Override
			public String getCallbackName() {
				return "regbridge-test-seed";
			}
		};
	}
}
