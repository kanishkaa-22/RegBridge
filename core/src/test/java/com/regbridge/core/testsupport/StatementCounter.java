package com.regbridge.core.testsupport;

import java.util.function.Supplier;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

/**
 * Counts the SQL statements Hibernate prepares (JPQL and native) while an action runs.
 * Needs hibernate.generate_statistics=true (set for all tests in config/application.yml).
 * JdbcTemplate statements used by tests to look up ids are not counted.
 */
public final class StatementCounter {

	/** What the action returned and how many statements it needed. */
	public record Counted<T>(T result, long statements) {
	}

	private final Statistics statistics;

	public StatementCounter(EntityManagerFactory entityManagerFactory) {
		this.statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
	}

	public <T> Counted<T> count(Supplier<T> action) {
		statistics.clear();
		T result = action.get();
		return new Counted<>(result, statistics.getPrepareStatementCount());
	}
}
