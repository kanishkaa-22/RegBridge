package com.regbridge.core.artifact;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Browse products (read-only). */
@RestController
@RequestMapping("/api/products")
public class ProductController {

	private final ProductService service;

	public ProductController(ProductService service) {
		this.service = service;
	}

	/** GET /api/products?page=&size=&sort= */
	@GetMapping
	public PageResponse<ProductListItem> list(Pageable pageable) {
		return service.list(pageable);
	}

	/** GET /api/products/{id} (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public ProductDetail detail(@PathVariable UUID id) {
		return service.detail(id);
	}
}
