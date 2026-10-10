package com.regbridge.core.coverage;

import java.time.LocalDate;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Coverage and gap report (read-only). asOf defaults to today in India. */
@RestController
@RequestMapping("/api/coverage")
public class CoverageController {

	private final CoverageService service;

	public CoverageController(CoverageService service) {
		this.service = service;
	}

	/** GET /api/coverage/summary?asOf=YYYY-MM-DD&regulationId=&productId= */
	@GetMapping("/summary")
	public CoverageSummary summary(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
			@RequestParam(required = false) UUID regulationId, @RequestParam(required = false) UUID productId) {
		return service.summary(asOf, regulationId, productId);
	}

	/**
	 * GET /api/coverage?asOf=&regulationId=&productId=&status=&reason=&hasApprovedMappings=&page=&size=&sort=
	 * status=not_applicable&hasApprovedMappings=true lists the contradictions to clean up.
	 */
	@GetMapping
	public PageResponse<CoverageCell> list(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
			@RequestParam(required = false) UUID regulationId, @RequestParam(required = false) UUID productId,
			@RequestParam(required = false) CoverageStatus status, @RequestParam(required = false) CoverageReason reason,
			@RequestParam(required = false) Boolean hasApprovedMappings, Pageable pageable) {
		return service.list(asOf, regulationId, productId, status, reason, hasApprovedMappings, pageable);
	}
}
