package com.regbridge.core.imports;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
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
import io.swagger.v3.oas.annotations.media.Schema;

/** Regulation imports: a pending batch per document, confirmed or rejected by a second reviewer. */
@RestController
@RequestMapping("/api/imports")
public class ImportController {

	/** Body of confirm, reject and cancel: the comment (required for reject). */
	@Schema(name = "ImportControllerDecisionRequest")
	public record DecisionRequest(String comment) {
	}

	/**
	 * Body of confirm: an optional comment, and a sign-off (item id + reason) for every item the verbatim check could
	 * not confirm; omitted or empty when every item's text was found.
	 */
	@Schema(name = "ImportControllerConfirmRequest")
	public record ConfirmRequest(String comment, List<ImportService.SignOff> signOffs) {
	}

	private final ImportService service;
	private final ImportReadService reads;

	public ImportController(ImportService service, ImportReadService reads) {
		this.service = service;
		this.reads = reads;
	}

	/** GET /api/imports?status=&regulationId=&documentId=&page=&size=&sort= (newest first by default). */
	@GetMapping
	public PageResponse<ImportBatchListItem> list(@RequestParam(required = false) ImportStatus status,
			@RequestParam(required = false) UUID regulationId, @RequestParam(required = false) UUID documentId,
			Pageable pageable) {
		return reads.list(new ImportQueries.Filter(status, regulationId, documentId), pageable);
	}

	/** GET /api/imports/{id}: the batch, its items (with diff and impact preview) and what it leaves unchanged. */
	@GetMapping("/{id}")
	public ImportBatchDetail get(@PathVariable UUID id) {
		return reads.get(id);
	}

	/** GET /api/imports/{id}/history: the batch's audit events, oldest first. */
	@GetMapping("/{id}/history")
	public ImportHistory history(@PathVariable UUID id) {
		return reads.history(id);
	}

	/** POST /api/imports: creates a pending batch (201). Nothing else changes until another reviewer confirms. */
	@PostMapping
	public ResponseEntity<ImportBatchDetail> create(
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) CreateImportRequest body) {
		ImportBatchDetail created = service.create(user.id(), body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(created.id()).toUri())
				.body(created);
	}

	/**
	 * POST /api/imports/{id}/confirm, optional {"comment": "...", "signOffs": [{"itemId": "...", "reason": "..."}]}:
	 * another reviewer; writes the requirements. Items whose text the verbatim check could not confirm need a sign-off.
	 */
	@PostMapping("/{id}/confirm")
	public ImportBatchDetail confirm(@PathVariable UUID id,
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) ConfirmRequest body) {
		return service.confirm(id, user.id(), body == null ? null : body.comment(),
				body == null ? List.of() : body.signOffs());
	}

	/** POST /api/imports/{id}/reject, {"comment": "..."} required: another reviewer. */
	@PostMapping("/{id}/reject")
	public ImportBatchDetail reject(@PathVariable UUID id,
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) DecisionRequest body) {
		return service.reject(id, user.id(), body == null ? null : body.comment());
	}

	/** POST /api/imports/{id}/cancel, optional {"comment": "..."}: only the reviewer who created it. */
	@PostMapping("/{id}/cancel")
	public ImportBatchDetail cancel(@PathVariable UUID id,
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) DecisionRequest body) {
		return service.cancel(id, user.id(), body == null ? null : body.comment());
	}
}
