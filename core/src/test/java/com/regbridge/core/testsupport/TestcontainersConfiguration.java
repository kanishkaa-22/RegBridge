package com.regbridge.core.testsupport;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Wires the shared container into a Spring test context. Use it through {@link WithPostgres}.
 * <ul>
 * <li>{@code @ServiceConnection}: the datasource points at the container, not at application.yml
 * (no DB_URL / DB_PASSWORD needed).</li>
 * <li>Flyway runs as the schema owner (the container's superuser), as regbridge_owner does in real use.</li>
 * <li>A Flyway afterMigrate callback then applies docs/db/runtime-role.sql and loads the seed (once per run).</li>
 * <li>Every pooled connection switches to the runtime role (SET ROLE regbridge_app): the tests run with exactly
 * the app's rights. Tests that must prove a trigger or constraint (not a permission) switch to the owner
 * explicitly, inside their transaction, with {@link OwnerSql}.</li>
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
	DynamicPropertyRegistrar runtimeRoleProperties(PostgreSQLContainer postgres) {
		return registry -> {
			registry.add("spring.flyway.user", postgres::getUsername);
			registry.add("spring.flyway.password", postgres::getPassword);
			registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET ROLE " + PostgresTestContainer.APP_ROLE);
		};
	}

	@Bean
	OwnerSql ownerSql(JdbcTemplate jdbc) {
		return new OwnerSql(jdbc, PostgresTestContainer.owner(), PostgresTestContainer.APP_ROLE);
	}

	@Bean
	Callback grantsAndSeedAfterMigrate() {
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
				PostgresTestContainer.applyRuntimeRoleOnce();
				PostgresTestContainer.loadSeedOnce();
			}

			@Override
			public String getCallbackName() {
				return "regbridge-test-grants-and-seed";
			}
		};
	}
}
