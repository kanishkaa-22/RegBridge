package com.regbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import com.regbridge.core.testsupport.PostgresTestContainer;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The runtime role regbridge_app (docs/db/runtime-role.sql): it logs in and works with the app's data, but can't
 * delete, truncate (which would skip the audit triggers), change the schema, change the audit log or write
 * Flyway's history. Uses a real login as regbridge_app, as the app does in real use.
 */
@SpringBootTest
@WithPostgres
class RuntimeRoleTest {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	@Transactional
	void theAppsPooledConnectionsRunAsTheRuntimeRole() {
		assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(PostgresTestContainer.APP_ROLE);
	}

	@Test
	void theRuntimeRoleLogsInReadsAndWrites() throws SQLException {
		try (Connection c = login()) {
			c.setAutoCommit(false);
			try (Statement s = c.createStatement()) {
				var rs = s.executeQuery("select current_user, count(*) from requirement");
				rs.next();
				assertThat(rs.getString(1)).isEqualTo(PostgresTestContainer.APP_ROLE);
				assertThat(rs.getLong(2)).isPositive();
				// insert and update are allowed (rolled back)
				s.executeUpdate("update app_user set display_name = display_name where email = 'viewer@regbridge.local'");
				s.executeUpdate("insert into regulator (code, name, jurisdiction) values ('RT-TEST', 'Runtime role test', 'IN')");
				assertThat(s.executeQuery("select count(*) from audit_log").next()).isTrue();
			}
			finally {
				c.rollback();
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"delete from mapping where false",                                    // no DELETE at all
			"truncate mapping",                                                   // TRUNCATE skips the audit triggers
			"truncate audit_log",
			"update audit_log set actor_id = null where false",                   // the audit log is append-only
			"delete from audit_log where false",
			"update document_page set content = '' where false",                 // a document's pages are append-only (V11)
			"update import_item_check set reason = '' where false",               // sign-offs are final (V12)
			"insert into flyway_schema_history (installed_rank, description, type, script, installed_by, execution_time,"
					+ " success) values (999, 'x', 'SQL', 'x', 'x', 0, true)",   // Flyway's history is read-only
			"create table rt_test (id int)",                                      // no DDL
			"drop table mapping",
			"alter table mapping add column rt_test int",
			"create index rt_test on mapping (status)"})
	void theRuntimeRoleIsRefused(String sql) throws SQLException {
		try (Connection c = login(); Statement s = c.createStatement()) {
			c.setAutoCommit(false);
			assertThatThrownBy(() -> s.execute(sql)).isInstanceOf(SQLException.class)
					.satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));   // insufficient_privilege
			c.rollback();
		}
	}

	@Test
	void theRuntimeRoleCannotBecomeTheOwner() throws SQLException {
		try (Connection c = login(); Statement s = c.createStatement()) {
			assertThatThrownBy(() -> s.execute("set role " + PostgresTestContainer.owner()))
					.isInstanceOf(SQLException.class)
					.satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
		}
	}

	private static Connection login() throws SQLException {
		PostgreSQLContainer postgres = PostgresTestContainer.get();
		return DriverManager.getConnection(postgres.getJdbcUrl(), PostgresTestContainer.APP_ROLE,
				PostgresTestContainer.APP_ROLE_TEST_PASSWORD);
	}
}
