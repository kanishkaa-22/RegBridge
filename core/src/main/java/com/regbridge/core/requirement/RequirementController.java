package com.regbridge.core.requirement;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Browse and search requirements (read-only). */
@RestController
@RequestMapping("/api/requirements")
public class RequirementController {

	private final RequirementService service;

	public RequirementController(RequirementService service) {
		this.service = service;
	}

	/** GET /api/requirements?regulationId=&current=true&q=&page=&size=&sort= (current defaults to true). */
	@GetMapping
	public PageResponse<RequirementListItem> list(@RequestParam(required = false) UUID regulationId,
			@RequestParam(defaultValue = "true") boolean current, @RequestParam(required = false) String q,
			Pageable pageable) {
		return service.list(regulationId, current, q, pageable);
	}

	/** GET /api/requirements/{id} (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public RequirementDetail detail(@PathVariable UUID id) {
		return service.detail(id);
	}
}
