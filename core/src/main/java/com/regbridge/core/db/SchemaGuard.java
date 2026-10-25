package com.regbridge.core.db;

import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.ValidateResult;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The app refuses to start unless the database's schema is exactly what its migrations describe: none pending, none
 * changed after it was applied (Flyway's validation, read-only, as the app's own role). The real instance runs with
 * Flyway off (REGBRIDGE_FLYWAY_ENABLED=false; migrations are a separate step, Migrate), so a database nobody migrated
 * stops here: after every bean is ready but before the web server takes a request. Where Flyway runs inside the app
 * (development, the demo, tests, the E2E) it has just migrated, so there is nothing to check; the app's role may not
 * even read flyway_schema_history yet on a first start (runtime-role.sql grants it after the first migration).
 */
@Component
public class SchemaGuard implements SmartInitializingSingleton {

	private final DataSource dataSource;
	private final boolean flywayInApp;

	public SchemaGuard(DataSource dataSource, @Value("${spring.flyway.enabled:true}") boolean flywayInApp) {
		this.dataSource = dataSource;
		this.flywayInApp = flywayInApp;
	}

	@Override
	public void afterSingletonsInstantiated() {
		if (!flywayInApp) {
			check(Flyway.configure().dataSource(dataSource).locations(Migrate.LOCATION).cleanDisabled(true).load());
		}
	}

	static void check(Flyway flyway) {
		ValidateResult result = flyway.validateWithResult();
		if (!result.validationSuccessful) {
			List<String> problems = result.invalidMigrations.stream()
					.map(invalid -> invalid.version + " " + invalid.description + ": " + invalid.errorDetails.errorMessage)
					.toList();
			throw new IllegalStateException("The database's schema doesn't match this version of the app ("
					+ (problems.isEmpty() ? result.getAllErrorMessages() : String.join("; ", problems))
					+ "). Migrate it first as the schema owner (com.regbridge.core.db.Migrate, docs/real-data/setup.md),"
					+ " then run docs/db/runtime-role.sql again.");
		}
	}
}
