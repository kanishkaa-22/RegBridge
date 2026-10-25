package com.regbridge.core.db;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import javax.sql.DataSource;

import com.regbridge.core.testsupport.WithPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The schema check on the test container, as the app's own role (read-only): the migrated database passes; a
 * migration the database hasn't applied (a test-only V999 that is never executed) stops the app. Only an instance
 * without Flyway in the app (the real one) checks.
 */
@SpringBootTest
@WithPostgres
class SchemaGuardTest {

	@Autowired
	private DataSource dataSource;

	@Test
	void aFullyMigratedDatabasePasses() {
		assertThatCode(() -> SchemaGuard.check(flyway(Migrate.LOCATION))).doesNotThrowAnyException();
	}

	@Test
	void aPendingMigrationStopsTheAppWithWhatToDo() {
		assertThatIllegalStateException()
				.isThrownBy(() -> SchemaGuard.check(flyway(Migrate.LOCATION, "classpath:db/test-pending")))
				.withMessageContaining("999")
				.withMessageContaining("com.regbridge.core.db.Migrate");
	}

	@Test
	void theRealInstanceChecksOnStartAnAppThatMigratesItselfDoesNot() {
		assertThatCode(() -> new SchemaGuard(dataSource, false).afterSingletonsInstantiated()).doesNotThrowAnyException();
		DataSource untouched = mock(DataSource.class);
		new SchemaGuard(untouched, true).afterSingletonsInstantiated();
		verifyNoInteractions(untouched);
	}

	private Flyway flyway(String... locations) {
		return Flyway.configure().dataSource(dataSource).locations(locations).cleanDisabled(true).load();
	}
}
