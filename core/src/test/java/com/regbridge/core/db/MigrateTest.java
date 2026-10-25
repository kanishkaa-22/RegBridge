package com.regbridge.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

/** The migration tool's choice of database: from the JDBC URL, and never regbridge_dev. */
class MigrateTest {

	@Test
	void theDatabaseNameComesFromTheUrl() {
		assertThat(Migrate.databaseName(Migrate.DEFAULT_URL)).isEqualTo("regbridge");
		assertThat(Migrate.databaseName("jdbc:postgresql://db.example:6543/regbridge?ssl=true")).isEqualTo("regbridge");
		assertThat(Migrate.databaseName("jdbc:postgresql://localhost/regbridge_dev")).isEqualTo("regbridge_dev");
	}

	@Test
	void urlsWithoutADatabaseOrForAnotherDriverAreRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> Migrate.databaseName("jdbc:postgresql://localhost:5432/"))
				.withMessageContaining("No database name");
		assertThatIllegalArgumentException().isThrownBy(() -> Migrate.databaseName("jdbc:mysql://localhost/regbridge"))
				.withMessageContaining("Not a PostgreSQL JDBC URL");
	}

	@Test
	void regbridgeDevIsLeftToTheDevelopmentBackendAndTheResetScript() {
		assertThat(Migrate.refusal("regbridge_dev")).contains("reset-demo.ps1").contains("Nothing changed");
		assertThat(Migrate.refusal("regbridge")).isNull();
	}
}
