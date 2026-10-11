package com.regbridge.core.impact;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Change impact report (read-only), as of today in India. Carrying an item forward is done on the source:
 * POST /api/mappings/{id}/carry-forward or POST /api/applicability/{id}/carry-forward.
 */
@RestController
@RequestMapping("/api/impacts")
public class ImpactController {

	private final ImpactService service;

	public ImpactController(ImpactService service) {
		this.service = service;
	}

	/** GET /api/impacts?regulationId=&productId=&type=&state=open|resolved&urgency=&page=&size=&sort= */
	@GetMapping
	public PageResponse<ImpactItem> list(@RequestParam(required = false) UUID regulationId,
			@RequestParam(required = false) UUID productId, @RequestParam(required = false) ImpactType type,
			@RequestParam(required = false) ImpactState state, @RequestParam(required = false) ImpactUrgency urgency,
			Pageable pageable) {
		return service.list(regulationId, productId, type, state, urgency, pageable);
	}

	/** GET /api/impacts/summary?regulationId=&productId= */
	@GetMapping("/summary")
	public ImpactSummary summary(@RequestParam(required = false) UUID regulationId,
			@RequestParam(required = false) UUID productId) {
		return service.summary(regulationId, productId);
	}
}
