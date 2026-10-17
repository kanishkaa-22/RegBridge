package com.regbridge.core.mapping;

import java.util.UUID;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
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
	private final ManualMappingService manualMappingService;
	private final MappingHistoryService mappingHistoryService;
	private final MappingCarryForwardService carryForwardService;
	private final DevAuthUserIdResolver userIdResolver;

	public MappingController(MappingQueueService mappingQueueService,
			MappingDecisionService mappingDecisionService, ManualMappingService manualMappingService,
			MappingHistoryService mappingHistoryService, MappingCarryForwardService carryForwardService,
			DevAuthUserIdResolver userIdResolver) {
		this.mappingQueueService = mappingQueueService;
		this.mappingDecisionService = mappingDecisionService;
		this.manualMappingService = manualMappingService;
		this.mappingHistoryService = mappingHistoryService;
		this.carryForwardService = carryForwardService;
		this.userIdResolver = userIdResolver;
	}

	/**
	 * GET /api/mappings?status=pending|approved|rejected&flag=&page=&size=&sort=
	 * (default pending; unknown status = 400). flag: only mappings with a flag starting with it, e.g. flag=audit for
	 * the AI's audit sample (reviewers decide those first). Returns one page (PageResponse).
	 */
	@GetMapping
	public PageResponse<MappingQueueItem> list(@RequestParam(defaultValue = "pending") MappingStatus status,
			@RequestParam(required = false) String flag, Pageable pageable) {
		return mappingQueueService.listByStatus(status, flag, pageable);
	}

	/** GET /api/mappings/{id}: one mapping (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public MappingQueueItem get(@PathVariable UUID id) {
		return mappingQueueService.get(id);
	}

	/**
	 * GET /api/mappings/{id}/history: the mapping's timeline from the audit log, oldest first, with its
	 * current state on top. Deleted mappings are still answered; 404 only if the id was never audited.
	 * Open to everyone in dev, like the other GETs (to be restricted by role with real authentication).
	 */
	@GetMapping("/{id}/history")
	public MappingHistory history(@PathVariable UUID id) {
		return mappingHistoryService.history(id);
	}

	/**
	 * POST /api/mappings, body {"requirementId": "...", "artifactId": "...", "note": "..."}:
	 * a reviewer proposes a manual mapping. 201 Created with a Location header.
	 */
	@PostMapping
	public ResponseEntity<MappingQueueItem> create(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) CreateMappingRequest body) {
		UUID userId = userIdResolver.resolve(userIdHeader);
		MappingQueueItem created = manualMappingService.create(userId, body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(created.id()).toUri())
				.body(created);
	}

	/**
	 * POST /api/mappings/{id}/carry-forward, optional body {"note": "..."}: proposes an approved mapping again
	 * on the newest wording and the newest non-expired artifact version. 201 Created with the new pending
	 * mapping (origin carried_forward); another reviewer must decide it.
	 */
	@PostMapping("/{id}/carry-forward")
	public ResponseEntity<MappingQueueItem> carryForward(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) CarryForwardRequest body) {
		UUID userId = userIdResolver.resolve(userIdHeader);
		MappingQueueItem created = carryForwardService.carryForward(id, userId, body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/mappings/{id}")
						.buildAndExpand(created.id()).toUri())
				.body(created);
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
