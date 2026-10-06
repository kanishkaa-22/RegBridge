package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Review queue and review decisions. Returns DTOs, never entities. */
@RestController
@RequestMapping("/api/mappings")
public class MappingController {

	private final MappingQueueService mappingQueueService;
	private final MappingDecisionService mappingDecisionService;
	private final DevAuthUserIdResolver userIdResolver;

	public MappingController(MappingQueueService mappingQueueService,
			MappingDecisionService mappingDecisionService, DevAuthUserIdResolver userIdResolver) {
		this.mappingQueueService = mappingQueueService;
		this.mappingDecisionService = mappingDecisionService;
		this.userIdResolver = userIdResolver;
	}

	/**
	 * GET /api/mappings?status=pending|approved|rejected&page=&size=&sort=
	 * (default pending; unknown status = 400). Returns one page (PageResponse).
	 */
	@GetMapping
	public PageResponse<MappingQueueItem> list(@RequestParam(defaultValue = "pending") MappingStatus status,
			Pageable pageable) {
		return mappingQueueService.listByStatus(status, pageable);
	}

	/** POST /api/mappings/{id}/approve, optional body {"comment": "..."}. */
	@PostMapping("/{id}/approve")
	public MappingQueueItem approve(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) DecisionRequest body) {
		UUID userId = userIdResolver.resolve(userIdHeader);
		return mappingDecisionService.approve(id, userId, body == null ? null : body.comment());
	}

	/** POST /api/mappings/{id}/reject, body {"comment": "..."} (required). */
	@PostMapping("/{id}/reject")
	public MappingQueueItem reject(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) DecisionRequest body) {
		UUID userId = userIdResolver.resolve(userIdHeader);
		return mappingDecisionService.reject(id, userId, body == null ? null : body.comment());
	}
}
