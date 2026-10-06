package com.regbridge.core.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

class SortOptionsTest {

	private final SortOptions options = SortOptions.of("g.id",
			List.of(SortOptions.key("citation", "g.citation"),
					SortOptions.nullableKey("publishedDate", "g.publishedDate")),
			Sort.by("citation"));

	@Test
	void noSortRequestedUsesTheDefaultPlusId() {
		SortOptions.Resolved resolved = options.resolve(Sort.unsorted());

		assertThat(resolved.orderBy()).isEqualTo("order by g.citation asc, g.id asc");
		assertThat(resolved.applied()).containsExactly("citation,asc", "id,asc");
	}

	@Test
	void requestedKeysMapToTheirExpressionsAndIdIsAlwaysLast() {
		SortOptions.Resolved resolved = options.resolve(Sort.by(Sort.Order.desc("publishedDate"),
				Sort.Order.asc("citation")));

		assertThat(resolved.orderBy())
				.isEqualTo("order by g.publishedDate desc nulls last, g.citation asc, g.id asc");
		assertThat(resolved.applied()).containsExactly("publishedDate,desc", "citation,asc", "id,asc");
	}

	@Test
	void nullableKeysSortNullsLastInBothDirections() {
		assertThat(options.resolve(Sort.by(Sort.Order.asc("publishedDate"))).orderBy())
				.startsWith("order by g.publishedDate asc nulls last");
	}

	@Test
	void unknownKeyIs400ListingTheAllowedKeys() {
		assertThatThrownBy(() -> options.resolve(Sort.by("body")))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'body' is not allowed; use one of: citation, publishedDate.");
	}

	@Test
	void clientTextNeverReachesTheQuery() {
		assertThatThrownBy(() -> options.resolve(Sort.by("citation; drop table regulation")))
				.isInstanceOf(InvalidInputException.class);
	}

	@Test
	void repeatedKeyIsUsedOnce() {
		assertThat(options.resolve(Sort.by("citation", "citation")).applied())
				.containsExactly("citation,asc", "id,asc");
	}

	@Test
	void defaultSortMustUseAnAllowedKey() {
		assertThatThrownBy(() -> SortOptions.of("g.id", List.of(SortOptions.key("citation", "g.citation")),
				Sort.by("title")))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
