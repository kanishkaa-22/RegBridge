package com.regbridge.core.db;

import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.ValidateResult;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.stereotype.Component;

/**
 * The app refuses to start unless the database's schema is exactly what its migrations describe: none pending, none
 * changed after it was applied (Flyway's validation, read-only, as the app's own role). The real instance runs with
 * Flyway off (REGBRIDGE_FLYWAY_ENABLED=false; migrations are a separate step, Migrate), so a database nobody migrated
 * stops here. The check runs as soon as this bean is created, and JPA's EntityManagerFactory depends on it
 * (BeforeJpa, the same mechanism Spring Boot uses to run Flyway first): Hibernate's own schema validation
 * (ddl-auto: validate) would otherwise fail first with "missing column ..." instead of saying what to do.
 * SchemaBehindFailureAnalyzer turns the refusal into a short startup message. Where Flyway runs inside the app
 * (development, the demo, tests, the E2E) it has just migrated, so there is nothing to check; the app's role may not
 * even read flyway_schema_history yet on a first start (runtime-role.sql grants it after the first migration).
 */
@Component
public class SchemaGuard implements InitializingBean {

	private final DataSource dataSource;
	private final boolean flywayInApp;

	public SchemaGuard(DataSource dataSource, @Value("${spring.flyway.enabled:true}") boolean flywayInApp) {
		this.dataSource = dataSource;
		this.flywayInApp = flywayInApp;
	}

	@Override
	public void afterPropertiesSet() {
		if (!flywayInApp) {
			check(Flyway.configure().dataSource(dataSource).locations(Migrate.LOCATION).cleanDisabled(true).load());
		}
	}

	static void check(Flyway flyway) {
		ValidateResult result = flyway.validateWithResult();
		if (!result.validationSuccessful) {
			List<String> problems = result.invalidMigrations.stream()
					// only Flyway's first line: its second suggests ignoring pending migrations, never right here
					.map(invalid -> invalid.version + " " + invalid.description + ": "
							+ firstSentence(invalid.errorDetails.errorMessage))
					.toList();
			throw new SchemaBehindException(problems.isEmpty() ? result.getAllErrorMessages() : String.join("; ", problems));
		}
	}

	/** Flyway's first line, without its closing full stop (the message wraps it in brackets). */
	static String firstSentence(String flywayMessage) {
		String first = flywayMessage == null ? "" : flywayMessage.lines().findFirst().orElse("").strip();
		return first.endsWith(".") ? first.substring(0, first.length() - 1) : first;
	}

	/** The database's schema doesn't match this version of the app; the message is one sentence saying what to do. */
	public static class SchemaBehindException extends IllegalStateException {

		static final String ACTION = "Migrate it first as the schema owner (com.regbridge.core.db.Migrate, "
				+ "docs/real-data/setup.md), then run docs/db/runtime-role.sql again.";

		private final String problems;

		SchemaBehindException(String problems) {
			super("The database's schema doesn't match this version of the app (" + problems + "). " + ACTION);
			this.problems = problems;
		}

		public String problems() {
			return problems;
		}
	}

	/** Makes JPA's EntityManagerFactory (and so Hibernate's schema validation) wait for the schema check. */
	@Component
	static class BeforeJpa extends EntityManagerFactoryDependsOnPostProcessor {

		BeforeJpa() {
			super(SchemaGuard.class);
		}
	}
}
