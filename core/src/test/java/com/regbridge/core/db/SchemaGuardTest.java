package com.regbridge.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import javax.sql.DataSource;

import com.regbridge.core.testsupport.WithPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The schema check on the test container, as the app's own role (read-only): the migrated database passes; a
 * migration the database hasn't applied (a test-only V999 that is never executed) stops the app, with one sentence
 * saying what to do. Only an instance without Flyway in the app (the real one) checks, and it checks before JPA starts:
 * Hibernate's schema validation would otherwise fail first with "missing column ...".
 */
@SpringBootTest
@WithPostgres
class SchemaGuardTest {

	@Autowired
	private DataSource dataSource;

	@Autowired
	private ConfigurableApplicationContext context;

	@Test
	void aFullyMigratedDatabasePasses() {
		assertThatCode(() -> SchemaGuard.check(flyway(Migrate.LOCATION))).doesNotThrowAnyException();
	}

	@Test
	void aPendingMigrationStopsTheAppWithWhatToDo() {
		assertThatThrownBy(() -> SchemaGuard.check(flyway(Migrate.LOCATION, "classpath:db/test-pending")))
				.isInstanceOf(SchemaGuard.SchemaBehindException.class)
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("999")
				.hasMessageContaining("com.regbridge.core.db.Migrate");
	}

	@Test
	void theRealInstanceChecksOnStartAnAppThatMigratesItselfDoesNot() {
		assertThatCode(() -> new SchemaGuard(dataSource, false).afterPropertiesSet()).doesNotThrowAnyException();
		DataSource untouched = mock(DataSource.class);
		new SchemaGuard(untouched, true).afterPropertiesSet();
		verifyNoInteractions(untouched);
	}

	@Test
	void jpaWaitsForTheSchemaCheck() {
		ConfigurableListableBeanFactory beans = context.getBeanFactory();
		String guard = beans.getBeanNamesForType(SchemaGuard.class)[0];
		assertThat(beans.getBeanDefinition("entityManagerFactory").getDependsOn()).contains(guard);
	}

	@Test
	void aRefusedStartIsReportedAsOneSentenceAndWhatToDo() {
		SchemaGuard.SchemaBehindException behind = new SchemaGuard.SchemaBehindException(
				"15 requirement context: Detected resolved migration not applied to database");
		FailureAnalysis analysis = new SchemaBehindFailureAnalyzer().analyze(new IllegalStateException("wrapper", behind));
		assertThat(analysis.getDescription()).isEqualTo("The database's schema doesn't match this version of the app "
				+ "(15 requirement context: Detected resolved migration not applied to database).");
		assertThat(analysis.getAction()).startsWith("Migrate it first as the schema owner");
	}

	@Test
	void onlyFlywaysFirstLineIsKeptWithoutItsAdvice() {
		assertThat(SchemaGuard.firstSentence("Detected resolved migration not applied to database: 15.\n"
				+ "To fix this error, either run migrate, or set -ignoreMigrationPatterns='*:pending'."))
				.isEqualTo("Detected resolved migration not applied to database: 15");
		assertThat(SchemaGuard.firstSentence("Migration checksum mismatch")).isEqualTo("Migration checksum mismatch");
		assertThat(SchemaGuard.firstSentence(null)).isEmpty();
	}

	private Flyway flyway(String... locations) {
		return Flyway.configure().dataSource(dataSource).locations(locations).cleanDisabled(true).load();
	}
}
