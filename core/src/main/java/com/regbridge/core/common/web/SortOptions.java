package com.regbridge.core.common.web;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Sort;

/**
 * The sort keys one list endpoint allows, and how each maps to a fixed query fragment.
 * <ul>
 * <li>Unknown key → 400 listing the allowed keys (no client text ever reaches the query).</li>
 * <li>No sort requested → the endpoint's default order.</li>
 * <li>The id is always appended last, so rows with equal values never swap between pages.</li>
 * <li>Nullable keys sort nulls last in both directions.</li>
 * </ul>
 */
public final class SortOptions {

	/** One allowed key: the name clients use and the JPQL/SQL expression it maps to. */
	public record Key(String name, String expression, boolean nullable) {
	}

	/** The result: an ORDER BY clause for the query and the applied order for the response. */
	public record Resolved(String orderBy, List<String> applied) {
	}

	private final String idExpression;
	private final Map<String, Key> keys = new LinkedHashMap<>();
	private final Sort defaultSort;

	private SortOptions(String idExpression, List<Key> keys, Sort defaultSort) {
		this.idExpression = idExpression;
		keys.forEach(key -> this.keys.put(key.name(), key));
		this.defaultSort = defaultSort;
		defaultSort.forEach(order -> {
			if (!this.keys.containsKey(order.getProperty())) {
				throw new IllegalArgumentException("Default sort uses unknown key " + order.getProperty());
			}
		});
	}

	public static SortOptions of(String idExpression, List<Key> keys, Sort defaultSort) {
		return new SortOptions(idExpression, keys, defaultSort);
	}

	public static Key key(String name, String expression) {
		return new Key(name, expression, false);
	}

	public static Key nullableKey(String name, String expression) {
		return new Key(name, expression, true);
	}

	public Resolved resolve(Sort requested) {
		Sort sort = requested == null || requested.isUnsorted() ? defaultSort : requested;
		List<String> clauses = new ArrayList<>();
		List<String> applied = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (Sort.Order order : sort) {
			Key key = keys.get(order.getProperty());
			if (key == null) {
				throw new InvalidInputException("Sort '%s' is not allowed; use one of: %s."
						.formatted(order.getProperty(), String.join(", ", keys.keySet())));
			}
			if (!seen.add(key.name())) {
				continue;
			}
			String direction = order.isAscending() ? "asc" : "desc";
			clauses.add(key.expression() + " " + direction + (key.nullable() ? " nulls last" : ""));
			applied.add(key.name() + "," + direction);
		}
		clauses.add(idExpression + " asc");
		applied.add("id,asc");
		return new Resolved("order by " + String.join(", ", clauses), List.copyOf(applied));
	}
}
