package com.regbridge.core.suggestion;

import java.util.UUID;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.suggestion.SuggestionRunResult.SuggestionRunSummary;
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

/**
 * Suggestion intake for the AI service (a service account), and the runs it submitted. Dev identity via
 * X-User-Id like every caller; with Spring Security this becomes OAuth2 client credentials (CLAUDE.md).
 */
@RestController
@RequestMapping("/api/suggestion-runs")
public class SuggestionRunController {

	private final SuggestionIntakeService intake;
	private final SuggestionReadService reads;
	private final DevAuthUserIdResolver userIdResolver;

	public SuggestionRunController(SuggestionIntakeService intake, SuggestionReadService reads,
			DevAuthUserIdResolver userIdResolver) {
		this.intake = intake;
		this.reads = reads;
		this.userIdResolver = userIdResolver;
	}

	/**
	 * POST /api/suggestion-runs: 201 with Location and one result per suggestion; 200 with the original run
	 * when the idempotencyKey was already used by this service account (a retry).
	 */
	@PostMapping
	public ResponseEntity<SuggestionRunResult> submit(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) SubmitSuggestionsRequest body) {
		SuggestionRunResult result = intake.submit(userIdResolver.resolve(userIdHeader), body);
		if (result.replayed()) {
			return ResponseEntity.ok(result);
		}
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(result.run().id()).toUri())
				.body(result);
	}

	/** GET /api/suggestion-runs?model=&modelVersion=&page=&size=&sort= (newest first). */
	@GetMapping
	public PageResponse<SuggestionRunSummary> list(@RequestParam(required = false) String model,
			@RequestParam(required = false) String modelVersion, Pageable pageable) {
		return reads.list(model, modelVersion, pageable);
	}

	/** GET /api/suggestion-runs/{id}: the run and its mappings with their current status. */
	@GetMapping("/{id}")
	public SuggestionRunDetail get(@PathVariable UUID id) {
		return reads.get(id);
	}
}
