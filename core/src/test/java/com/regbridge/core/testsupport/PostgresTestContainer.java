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
 * <p>
 * Roles, as in real use: the container's superuser ({@link #owner()}) owns the schema and runs Flyway;
 * {@link #APP_ROLE} is the app's runtime role, created at start and granted by the real
 * docs/db/runtime-role.sql after the migrations. Test connections switch to it (SET ROLE), see
 * TestcontainersConfiguration.
 */
public final class PostgresTestContainer {

	/** Same major version as the real server (local: 18.6). */
	static final DockerImageName IMAGE = DockerImageName.parse("postgres:18");

	/** Maven runs tests with core/ as working directory; the seed and the role script live in docs/ at the repo root. */
	static final Path SEED_ON_HOST = Path.of("..", "docs", "synthetic-data", "seed-data.sql");
	static final String SEED_IN_CONTAINER = "/seed/seed-data.sql";
	static final Path ROLE_SCRIPT_ON_HOST = Path.of("..", "docs", "db", "runtime-role.sql");
	static final String ROLE_SCRIPT_IN_CONTAINER = "/seed/runtime-role.sql";

	/** The app's runtime role (docs/db/runtime-role.sql). */
	public static final String APP_ROLE = "regbridge_app";
	/** Test-only password of APP_ROLE in this throwaway container (used by the direct-login test). */
	public static final String APP_ROLE_TEST_PASSWORD = "throwaway-test-container-only";

	private static PostgreSQLContainer container;
	private static boolean seeded;
	private static boolean granted;

	private PostgresTestContainer() {
	}

	/** Creates and starts the container on first use, with the runtime role. Starting again is a no-op. */
	@SuppressWarnings("resource") // never closed on purpose: shared for the whole run, Ryuk removes it at JVM exit
	public static synchronized PostgreSQLContainer get() {
		if (container == null) {
			for (Path file : new Path[] {SEED_ON_HOST, ROLE_SCRIPT_ON_HOST}) {
				if (!Files.isRegularFile(file)) {
					throw new IllegalStateException(file.toAbsolutePath().normalize()
							+ " not found. Run the tests from core/ (e.g. .\\mvnw.cmd test).");
				}
			}
			container = new PostgreSQLContainer(IMAGE)
					.withCopyFileToContainer(MountableFile.forHostPath(SEED_ON_HOST), SEED_IN_CONTAINER)
					.withCopyFileToContainer(MountableFile.forHostPath(ROLE_SCRIPT_ON_HOST), ROLE_SCRIPT_IN_CONTAINER);
			container.start();
			// the role must exist before the first pooled connection switches to it; grants come after Flyway
			psql("-c", "CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_ROLE_TEST_PASSWORD + "'");
		}
		return container;
	}

	/** The schema owner (the container's superuser; regbridge_owner in real use). */
	public static String owner() {
		return get().getUsername();
	}

	/**
	 * Applies docs/db/runtime-role.sql once per test run, exactly as in real use, after Flyway has created the
	 * tables (the script revokes rights on some of them). Called from TestcontainersConfiguration.
	 */
	static synchronized void applyRuntimeRoleOnce() {
		if (!granted) {
			psql("-v", "owner=" + owner(), "-f", ROLE_SCRIPT_IN_CONTAINER);
			granted = true;
		}
	}

	/**
	 * Loads seed-data.sql once per test run. The file uses psql commands (\set, \encoding), so it
	 * can't run over JDBC: psql runs it inside the container, as when it is loaded by hand.
	 * Called after Flyway has applied the migrations (see TestcontainersConfiguration).
	 */
	static synchronized void loadSeedOnce() {
		if (!seeded) {
			psql("-f", SEED_IN_CONTAINER);
			seeded = true;
		}
	}

	/** Runs psql in the container as the superuser, stopping at the first error. */
	private static void psql(String... arguments) {
		PostgreSQLContainer postgres = container;
		String[] command = new String[8 + arguments.length];
		String[] fixed = {"psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName()};
		System.arraycopy(fixed, 0, command, 0, fixed.length);
		System.arraycopy(arguments, 0, command, fixed.length, arguments.length);
		ExecResult result;
		try {
			result = postgres.execInContainer(command);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not run psql in the test container", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while running psql", ex);
		}
		if (result.getExitCode() != 0) {
			throw new IllegalStateException("psql " + String.join(" ", arguments) + " failed in the test container (exit code "
					+ result.getExitCode() + "):\n" + result.getStderr());
		}
	}
}
