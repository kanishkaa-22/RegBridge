package com.regbridge.core.db;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TimeZone;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * Migrations as a separate step (the real instance runs with Flyway off and holds only regbridge_app's password):
 * applies the app's own migrations (the same files and Flyway version as the app) as the schema owner. Shows what is
 * pending and asks for the database's name as confirmation. The owner's password comes from FLYWAY_PASSWORD or a
 * prompt (not echoed when a console is available); it is never printed or written anywhere. Run from core/:
 * <pre>
 * .\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.db.Migrate"
 * </pre>
 * The database defaults to regbridge on localhost:5432; another one is the first argument (a JDBC URL,
 * "-Dexec.args=jdbc:postgresql://host:port/name"). regbridge_dev is refused: the demo reset script and the
 * development backend migrate it themselves. Afterwards run docs/db/runtime-role.sql again as a superuser (the grants
 * on tables a migration created).
 */
public final class Migrate {

	static final String DEFAULT_URL = "jdbc:postgresql://localhost:5432/regbridge";
	static final String LOCATION = "classpath:db/migration";

	private static BufferedReader stdin;

	private Migrate() {
	}

	public static void main(String[] args) throws IOException {
		// exec:java runs inside Maven's JVM, whose zone on Windows can be the alias Asia/Calcutta, which PostgreSQL on
		// Debian 13 refuses at connect; the app runs in UTC too
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		String url = args.length > 0 && !args[0].isBlank() ? args[0].strip() : DEFAULT_URL;
		String database = databaseName(url);
		String refusal = refusal(database);
		if (refusal != null) {
			System.err.println(refusal);
			System.exit(1);
		}
		String user = System.getenv().getOrDefault("FLYWAY_USER", "regbridge_owner");
		String password = System.getenv("FLYWAY_PASSWORD");
		if (password == null || password.isEmpty()) {
			password = read("Password of " + user + ": ", true);
		}
		Flyway flyway = Flyway.configure().dataSource(url, user, password).locations(LOCATION).cleanDisabled(true)
				.load();
		MigrationInfo current = flyway.info().current();
		MigrationInfo[] pending = flyway.info().pending();
		System.out.println("Database " + database + ": schema version "
				+ (current == null ? "none (empty)" : current.getVersion()) + ", " + pending.length + " pending migration(s)"
				+ (pending.length == 0 ? "" : ": " + String.join(", ",
						Arrays.stream(pending).map(info -> "V" + info.getVersion() + " " + info.getDescription()).toList())));
		if (pending.length == 0) {
			System.out.println("Nothing to do.");
			return;
		}
		String answer = read("Type the database name (" + database + ") to apply them: ", false);
		if (!database.equals(answer == null ? null : answer.strip())) {
			System.err.println("Not confirmed. Nothing changed.");
			System.exit(1);
		}
		MigrateResult result = flyway.migrate();
		System.out.println("Applied " + result.migrationsExecuted + " migration(s); schema version now "
				+ result.targetSchemaVersion + ".");
		System.out.println("Next: run docs/db/runtime-role.sql as a superuser on " + database
				+ " again (grants on the new tables): psql -U postgres -d " + database
				+ " -v owner=regbridge_owner -f docs/db/runtime-role.sql");
	}

	/** The database's name from a JDBC URL such as jdbc:postgresql://localhost:5432/regbridge?ssl=true. */
	static String databaseName(String jdbcUrl) {
		if (!jdbcUrl.startsWith("jdbc:postgresql://")) {
			throw new IllegalArgumentException("Not a PostgreSQL JDBC URL: " + jdbcUrl);
		}
		String path = URI.create(jdbcUrl.substring("jdbc:".length())).getPath();
		if (path == null || path.length() <= 1) {
			throw new IllegalArgumentException("No database name in " + jdbcUrl);
		}
		return path.substring(1);
	}

	/** Why this tool won't migrate that database, or null. */
	static String refusal(String database) {
		if ("regbridge_dev".equals(database)) {
			return "regbridge_dev is migrated by the development backend and the demo reset script "
					+ "(docs/demo/reset-demo.ps1), not by this tool. Nothing changed.";
		}
		return null;
	}

	private static String read(String prompt, boolean secret) throws IOException {
		Console console = System.console();
		if (console != null) {
			if (!secret) {
				return console.readLine(prompt);
			}
			char[] chars = console.readPassword(prompt);
			if (chars == null) {
				return null;
			}
			String value = new String(chars);
			Arrays.fill(chars, ' ');
			return value;
		}
		System.err.print(prompt + (secret ? "(input is visible: no console) " : ""));
		if (stdin == null) {
			stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
		}
		return stdin.readLine();
	}
}
