package com.regbridge.core.mapping;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only review queue. Returns DTOs, never entities. */
@RestController
@RequestMapping("/api/mappings")
public class MappingController {

	private final MappingQueueService mappingQueueService;

	public MappingController(MappingQueueService mappingQueueService) {
		this.mappingQueueService = mappingQueueService;
	}

	/** GET /api/mappings?status=pending|approved|rejected (default pending; unknown value = 400). */
	@GetMapping
	public List<MappingQueueItem> list(@RequestParam(defaultValue = "pending") MappingStatus status) {
		return mappingQueueService.listByStatus(status);
	}
}
