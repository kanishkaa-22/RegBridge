package com.regbridge.core.artifact;

import java.util.UUID;

/** One row of GET /api/products (built directly by a JPQL constructor projection). */
public record ProductListItem(
		UUID id,
		String code,
		String name,
		String lineOfBusiness,
		String jurisdiction,
		boolean synthetic) {
}
