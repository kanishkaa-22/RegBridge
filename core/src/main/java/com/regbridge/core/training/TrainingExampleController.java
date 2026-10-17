package com.regbridge.core.training;

import java.time.Instant;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.MappingStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Training data for the AI service. Service accounts only (404 unknown user, 403 any other role): it carries
 * full texts and reviewer comments, and nothing else needs it.
 */
@RestController
@RequestMapping("/api/training-examples")
public class TrainingExampleController {

	private final TrainingExampleService service;
	private final DevAuthUserIdResolver userIdResolver;

	public TrainingExampleController(TrainingExampleService service, DevAuthUserIdResolver userIdResolver) {
		this.service = service;
		this.userIdResolver = userIdResolver;
	}

	/** GET /api/training-examples?status=approved|rejected&decidedAfter=ISO-8601&page=&size=&sort=decidedAt,asc */
	@GetMapping
	public PageResponse<TrainingExample> mappings(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestParam(required = false) MappingStatus status, @RequestParam(required = false) Instant decidedAfter,
			Pageable pageable) {
		return service.mappings(userIdResolver.resolve(userIdHeader), status, decidedAfter, pageable);
	}

	/** GET /api/training-examples/not-applicable?decidedAfter=ISO-8601&page=&size=&sort=decidedAt,asc */
	@GetMapping("/not-applicable")
	public PageResponse<NotApplicableExample> notApplicable(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestParam(required = false) Instant decidedAfter, Pageable pageable) {
		return service.notApplicable(userIdResolver.resolve(userIdHeader), decidedAfter, pageable);
	}
}
