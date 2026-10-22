package com.regbridge.core.suggestion;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/ai-metrics: the AI's track record from reviewers' decisions (people only; a first look, read-only). */
@RestController
public class AiMetricsController {

	private final AiMetricsService service;

	public AiMetricsController(AiMetricsService service) {
		this.service = service;
	}

	@GetMapping("/api/ai-metrics")
	public AiMetrics metrics() {
		return service.metrics();
	}
}
