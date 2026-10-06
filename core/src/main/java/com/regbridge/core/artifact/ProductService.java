package com.regbridge.core.artifact;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Browse products. Read-only. */
@Service
@Transactional(readOnly = true)
public class ProductService {

	static final SortOptions SORT = SortOptions.of("p.id",
			List.of(SortOptions.key("code", "p.code"), SortOptions.key("name", "p.name")),
			Sort.by("code"));

	private final ProductQueries queries;

	public ProductService(ProductQueries queries) {
		this.queries = queries;
	}

	public PageResponse<ProductListItem> list(Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(sort, pageable), sort.applied());
	}

	/** Product, in-force policy count and artifact counts per type (2 statements). */
	public ProductDetail detail(UUID id) {
		ProductDetailRow row = queries.findDetail(id)
				.orElseThrow(() -> new ResourceNotFoundException("product", id));
		return new ProductDetail(row.id(), row.code(), row.name(), row.lineOfBusiness(), row.jurisdiction(),
				row.inForcePolicyCount(), queries.artifactCounts(id), row.synthetic());
	}
}
