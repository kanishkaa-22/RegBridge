package com.regbridge.core.common.db;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.support.PageableExecutionUtils;

/**
 * Runs one page of a list query plus its count query.
 * The count query is skipped when the page itself shows the total (e.g. a first page that
 * isn't full), so a list costs 1 or 2 SQL statements, never more.
 */
public final class PagedQueries {

	private PagedQueries() {
	}

	/** JPQL list query (with its ORDER BY) and matching JPQL count query, same named parameters. */
	public static <T> Page<T> jpql(EntityManager entityManager, String select, String count,
			Map<String, Object> parameters, Class<T> type, Pageable pageable) {
		TypedQuery<T> query = entityManager.createQuery(select, type);
		parameters.forEach(query::setParameter);
		List<T> content = query
				.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList();
		return page(content, pageable, () -> {
			TypedQuery<Long> countQuery = entityManager.createQuery(count, Long.class);
			parameters.forEach(countQuery::setParameter);
			return countQuery.getSingleResult();
		});
	}

	/** Native count query (single number), same named parameters as its list query. */
	public static long nativeCount(EntityManager entityManager, String count, Map<String, Object> parameters) {
		Query countQuery = entityManager.createNativeQuery(count);
		parameters.forEach(countQuery::setParameter);
		return ((Number) countQuery.getSingleResult()).longValue();
	}

	/** Builds the page; the count supplier only runs when the total isn't known from the content. */
	public static <T> Page<T> page(List<T> content, Pageable pageable, Supplier<Long> count) {
		Pageable unsorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
		return PageableExecutionUtils.getPage(content, unsorted, count::get);
	}
}
