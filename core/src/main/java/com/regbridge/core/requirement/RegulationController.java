package com.regbridge.core.requirement;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Browse regulations (read-only). */
@RestController
@RequestMapping("/api/regulations")
public class RegulationController {

	private final RegulationService service;

	public RegulationController(RegulationService service) {
		this.service = service;
	}

	/** GET /api/regulations?regulator=SYN-IRA&docType=master_circular&page=&size=&sort= */
	@GetMapping
	public PageResponse<RegulationListItem> list(@RequestParam(required = false) String regulator,
			@RequestParam(required = false) String docType, Pageable pageable) {
		return service.list(regulator, docType, pageable);
	}

	/** GET /api/regulations/{id} (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public RegulationDetail detail(@PathVariable UUID id) {
		return service.detail(id);
	}
}
