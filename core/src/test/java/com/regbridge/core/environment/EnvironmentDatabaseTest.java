package com.regbridge.core.environment;

import static org.assertj.core.api.Assertions.assertThat;

import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The environment on the seeded test container (synthetic; no regbridge.data_kind set). Seed users are changed only
 * inside the test's transaction, which rolls back.
 */
@SpringBootTest
@WithPostgres
@Transactional
class EnvironmentDatabaseTest {

	@Autowired
	private EnvironmentService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Test
	void theSeedIsSyntheticWithEnoughReviewersForMakerChecker() {
		AppEnvironment environment = service.environment(true);
		assertThat(environment.dataKind()).isEqualTo(EnvironmentKind.synthetic);
		assertThat(environment.synthetic()).isTrue();
		assertThat(environment.singleOperator()).isFalse();
		assertThat(environment.otherEnvironmentUrl()).isNull();
	}

	@Test
	void withOnlyOneActivePersonWhoCanReviewItIsASingleOperatorEnvironment() {
		long reviewers = service.activeReviewers();
		jdbc.update("update app_user set is_active = false where is_active and role = 'reviewer'");
		assertThat(service.activeReviewers()).isLessThan(reviewers)
				.isEqualTo(jdbc.queryForObject("select count(*) from app_user where is_active and role = 'admin'",
						Long.class));
		assertThat(service.environment(true).singleOperator()).isTrue();
	}

	@Test
	void viewersAndServiceAccountsDontCountAsReviewers() {
		long reviewers = service.activeReviewers();
		long others = jdbc.queryForObject(
				"select count(*) from app_user where is_active and role in ('viewer', 'service')", Long.class);
		assertThat(others).isPositive();
		assertThat(reviewers).isEqualTo(jdbc.queryForObject(
				"select count(*) from app_user where is_active", Long.class) - others);
	}

	@Test
	void anonymousCallersAreNotToldAndCostOneStatementAPersonTwo() {
		StatementCounter counter = new StatementCounter(entityManagerFactory);
		Counted<AppEnvironment> anonymous = counter.count(() -> service.environment(false));
		assertThat(anonymous.result().singleOperator()).isNull();
		assertThat(anonymous.statements()).isEqualTo(1);
		assertThat(counter.count(() -> service.environment(true)).statements()).isEqualTo(2);
	}
}
