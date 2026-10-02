package com.regbridge.core.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The ONE throwaway PostgreSQL 18 container for the whole test run (static singleton).
 * Every Spring test context gets this same instance, so it starts once per JVM; Testcontainers'
 * cleanup container (Ryuk) removes it when the JVM exits.
 */
public final class PostgresTestContainer {

	/** Same major version as the real server (local: 18.6). */
	static final DockerImageName IMAGE = DockerImageName.parse("postgres:18");

	/** Maven runs tests with core/ as working directory; the seed lives in docs/ at the repo root. */
	static final Path SEED_ON_HOST = Path.of("..", "docs", "synthetic-data", "seed-data.sql");
	static final String SEED_IN_CONTAINER = "/seed/seed-data.sql";

	private static PostgreSQLContainer container;
	private static boolean seeded;

	private PostgresTestContainer() {
	}

	/** Creates and starts the container on first use. Starting again is a no-op. */
	@SuppressWarnings("resource") // never closed on purpose: shared for the whole run, Ryuk removes it at JVM exit
	public static synchronized PostgreSQLContainer get() {
		if (container == null) {
			if (!Files.isRegularFile(SEED_ON_HOST)) {
				throw new IllegalStateException("Seed file not found at " + SEED_ON_HOST.toAbsolutePath().normalize()
						+ ". Run the tests from core/ (e.g. .\\mvnw.cmd test).");
			}
			container = new PostgreSQLContainer(IMAGE)
					.withCopyFileToContainer(MountableFile.forHostPath(SEED_ON_HOST), SEED_IN_CONTAINER);
			container.start();
		}
		return container;
	}

	/**
	 * Loads seed-data.sql once per test run. The file uses psql commands (\set, \encoding), so it
	 * can't run over JDBC: psql runs it inside the container, as when it is loaded by hand.
	 * Called after Flyway has applied V1 + V2 (see TestcontainersConfiguration).
	 */
	static synchronized void loadSeedOnce() {
		if (seeded) {
			return;
		}
		PostgreSQLContainer postgres = get();
		ExecResult result;
		try {
			result = postgres.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q",
					"-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-f", SEED_IN_CONTAINER);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not run psql in the test container", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while loading the seed", ex);
		}
		if (result.getExitCode() != 0) {
			throw new IllegalStateException("Loading seed-data.sql into the test container failed (psql exit code "
					+ result.getExitCode() + "):\n" + result.getStderr());
		}
		seeded = true;
	}
}
