package com.regbridge.core.suggestion;

import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.suggestion.SuggestionRunResult.SuggestionRunSummary;
import com.regbridge.core.security.AuthenticatedUser;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Suggestion intake for the AI service (a service account, authenticated with X-API-Key), and the runs it
 * submitted.
 */
@RestController
@RequestMapping("/api/suggestion-runs")
public class SuggestionRunController {

	private final SuggestionIntakeService intake;
	private final SuggestionReadService reads;

	public SuggestionRunController(SuggestionIntakeService intake, SuggestionReadService reads) {
		this.intake = intake;
		this.reads = reads;
	}

	/**
	 * POST /api/suggestion-runs: 201 with Location and one result per suggestion; 200 with the original run
	 * when the idempotencyKey was already used by this service account (a retry).
	 */
	@PostMapping
	public ResponseEntity<SuggestionRunResult> submit(
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) SubmitSuggestionsRequest body) {
		SuggestionRunResult result = intake.submit(user.id(), body);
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
