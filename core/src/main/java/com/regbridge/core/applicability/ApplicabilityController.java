package com.regbridge.core.applicability;

import java.util.UUID;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.common.web.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Applicability decisions ("requirement doesn't apply to product") with maker-checker. Returns DTOs. */
@RestController
@RequestMapping("/api/applicability")
public class ApplicabilityController {

	private final ApplicabilityService service;
	private final ApplicabilityReadService readService;
	private final DevAuthUserIdResolver userIdResolver;

	public ApplicabilityController(ApplicabilityService service, ApplicabilityReadService readService,
			DevAuthUserIdResolver userIdResolver) {
		this.service = service;
		this.readService = readService;
		this.userIdResolver = userIdResolver;
	}

	/**
	 * GET /api/applicability?requirementId=&productId=&status=&kind=&active=&page=&size=&sort=
	 * Newest first by default. active=true: the not-applicable decisions coverage currently uses.
	 */
	@GetMapping
	public PageResponse<ApplicabilityItem> list(@RequestParam(required = false) UUID requirementId,
			@RequestParam(required = false) UUID productId, @RequestParam(required = false) ApplicabilityStatus status,
			@RequestParam(required = false) ApplicabilityKind kind, @RequestParam(required = false) Boolean active,
			Pageable pageable) {
		return readService.list(new ApplicabilityQueries.Filter(requirementId, productId, status, kind, active), pageable);
	}

	/** GET /api/applicability/{id} (404 Problem Details if unknown). */
	@GetMapping("/{id}")
	public ApplicabilityItem get(@PathVariable UUID id) {
		return readService.get(id);
	}

	/** GET /api/applicability/{id}/history: the record's audit events, oldest first. */
	@GetMapping("/{id}/history")
	public ApplicabilityHistory history(@PathVariable UUID id) {
		return readService.history(id);
	}

	/**
	 * POST /api/applicability, body {"requirementId": "...", "productId": "...", "reason": "..."}:
	 * proposes that the requirement doesn't apply to the product. 201 Created, pending.
	 */
	@PostMapping
	public ResponseEntity<ApplicabilityItem> propose(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) ProposeApplicabilityRequest body) {
		return created(service.propose(userIdResolver.resolve(userIdHeader), body));
	}

	/** POST /api/applicability/{id}/confirm, optional body {"comment": "..."}. */
	@PostMapping("/{id}/confirm")
	public ApplicabilityItem confirm(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) ReviewApplicabilityRequest body) {
		return service.confirm(id, userIdResolver.resolve(userIdHeader), body == null ? null : body.comment());
	}

	/** POST /api/applicability/{id}/reject, body {"comment": "..."} (required). */
	@PostMapping("/{id}/reject")
	public ApplicabilityItem reject(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) ReviewApplicabilityRequest body) {
		return service.reject(id, userIdResolver.resolve(userIdHeader), body == null ? null : body.comment());
	}

	/**
	 * POST /api/applicability/{id}/withdraw, body {"reason": "..."}: proposes withdrawing a confirmed
	 * decision. 201 Created with the new pending withdrawal record (its own maker-checker).
	 */
	@PostMapping("/{id}/withdraw")
	public ResponseEntity<ApplicabilityItem> withdraw(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) WithdrawApplicabilityRequest body) {
		return created(service.withdraw(id, userIdResolver.resolve(userIdHeader), body));
	}

	/**
	 * POST /api/applicability/{id}/carry-forward, body {"reason": "..."} (required, written for the new
	 * wording): proposes a confirmed decision again on the current wording. 201 Created, pending.
	 */
	@PostMapping("/{id}/carry-forward")
	public ResponseEntity<ApplicabilityItem> carryForward(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) CarryForwardApplicabilityRequest body) {
		return created(service.carryForward(id, userIdResolver.resolve(userIdHeader), body));
	}

	/** 201 with Location /api/applicability/{new id}. */
	private static ResponseEntity<ApplicabilityItem> created(ApplicabilityItem item) {
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/applicability/{id}")
						.buildAndExpand(item.id()).toUri())
				.body(item);
	}
}
