package com.regbridge.core.common.web;

import java.util.List;

import org.springframework.data.domain.Page;

/**
 * The one page shape for every list endpoint. Our own record instead of serializing Spring's
 * Page: Spring Data doesn't promise a stable JSON layout for PageImpl.
 *
 * @param items      the rows of this page
 * @param page       0-based page index
 * @param size       page size actually used (requests above the maximum are capped)
 * @param totalItems rows over all pages
 * @param totalPages number of pages
 * @param hasNext    whether a next page exists
 * @param sort       the order actually applied, e.g. ["citation,asc", "id,asc"]
 */
public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages,
		boolean hasNext, List<String> sort) {

	public static <T> PageResponse<T> of(Page<T> page, List<String> sort) {
		return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
				page.getTotalPages(), page.hasNext(), sort);
	}
}
