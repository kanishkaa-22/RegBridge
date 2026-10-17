package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Browse artifacts (read-only). */
@RestController
@RequestMapping("/api/artifacts")
public class ArtifactController {

	private final ArtifactService service;

	public ArtifactController(ArtifactService service) {
		this.service = service;
	}

	/**
	 * GET /api/artifacts?productId=&type=form|rule|rate|guideline&inForceOn=YYYY-MM-DD&includeBody=true&page=&size=&sort=
	 * (includeBody adds body and attributes to each row; default false)
	 */
	@GetMapping
	public PageResponse<ArtifactListItem> list(@RequestParam(required = false) UUID productId,
			@RequestParam(required = false) ArtifactType type,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inForceOn,
			@RequestParam(defaultValue = "false") boolean includeBody, Pageable pageable) {
		return service.list(productId, type, inForceOn, includeBody, pageable);
	}

	/** GET /api/artifacts/{id} (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public ArtifactDetail detail(@PathVariable UUID id) {
		return service.detail(id);
	}
}
