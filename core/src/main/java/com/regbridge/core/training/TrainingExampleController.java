package com.regbridge.core.training;

import java.time.Instant;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.security.AuthenticatedUser;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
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

	public TrainingExampleController(TrainingExampleService service) {
		this.service = service;
	}

	/** GET /api/training-examples?status=approved|rejected&decidedAfter=ISO-8601&page=&size=&sort=decidedAt,asc */
	@GetMapping
	public PageResponse<TrainingExample> mappings(
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestParam(required = false) MappingStatus status, @RequestParam(required = false) Instant decidedAfter,
			Pageable pageable) {
		return service.mappings(user.id(), status, decidedAfter, pageable);
	}

	/** GET /api/training-examples/not-applicable?decidedAfter=ISO-8601&page=&size=&sort=decidedAt,asc */
	@GetMapping("/not-applicable")
	public PageResponse<NotApplicableExample> notApplicable(
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestParam(required = false) Instant decidedAfter, Pageable pageable) {
		return service.notApplicable(user.id(), decidedAfter, pageable);
	}
}
