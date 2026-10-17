package com.regbridge.core.testsupport;

import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs SQL as the schema owner instead of the runtime role, for tests that must reach a trigger or constraint
 * (a safety net) rather than a missing permission, or that need a right the app doesn't have (e.g. DELETE).
 * <p>
 * It stays inside the test's own transaction, so it sees the test's uncommitted rows and is rolled back with it:
 * a savepoint, then SET LOCAL ROLE owner, the SQL, and back to the runtime role. If the SQL fails, rolling back to
 * the savepoint also restores the runtime role, and the failure is rethrown unchanged for the test to inspect.
 */
public class OwnerSql {

	private static final String SAVEPOINT = "owner_sql";

	private final JdbcTemplate jdbc;
	private final String owner;
	private final String appRole;

	public OwnerSql(JdbcTemplate jdbc, String owner, String appRole) {
		this.jdbc = jdbc;
		this.owner = owner;
		this.appRole = appRole;
	}

	/** jdbc.update(sql, args) as the owner. */
	public int update(String sql, Object... args) {
		return call(() -> jdbc.update(sql, args));
	}

	public <T> T call(Supplier<T> work) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("OwnerSql needs the test's transaction (annotate the test @Transactional)");
		}
		jdbc.execute("savepoint " + SAVEPOINT);
		jdbc.execute("set local role " + owner);
		T result;
		try {
			result = work.get();
		}
		catch (DataAccessException ex) {
			jdbc.execute("rollback to savepoint " + SAVEPOINT);   // also undoes the SET LOCAL ROLE
			throw ex;
		}
		jdbc.execute("set local role " + appRole);
		jdbc.execute("release savepoint " + SAVEPOINT);
		return result;
	}
}
