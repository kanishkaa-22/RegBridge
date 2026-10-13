package com.regbridge.core.imports;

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

/** Regulation imports: a pending batch per document, confirmed or rejected by a second reviewer. */
@RestController
@RequestMapping("/api/imports")
public class ImportController {

	/** Body of confirm, reject and cancel: the comment (required for reject). */
	public record DecisionRequest(String comment) {
	}

	private final ImportService service;
	private final ImportReadService reads;
	private final DevAuthUserIdResolver userIdResolver;

	public ImportController(ImportService service, ImportReadService reads, DevAuthUserIdResolver userIdResolver) {
		this.service = service;
		this.reads = reads;
		this.userIdResolver = userIdResolver;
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
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) CreateImportRequest body) {
		ImportBatchDetail created = service.create(userIdResolver.resolve(userIdHeader), body);
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(created.id()).toUri())
				.body(created);
	}

	/** POST /api/imports/{id}/confirm, optional {"comment": "..."}: another reviewer; writes the requirements. */
	@PostMapping("/{id}/confirm")
	public ImportBatchDetail confirm(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) DecisionRequest body) {
		return service.confirm(id, userIdResolver.resolve(userIdHeader), body == null ? null : body.comment());
	}

	/** POST /api/imports/{id}/reject, {"comment": "..."} required: another reviewer. */
	@PostMapping("/{id}/reject")
	public ImportBatchDetail reject(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) DecisionRequest body) {
		return service.reject(id, userIdResolver.resolve(userIdHeader), body == null ? null : body.comment());
	}

	/** POST /api/imports/{id}/cancel, optional {"comment": "..."}: only the reviewer who created it. */
	@PostMapping("/{id}/cancel")
	public ImportBatchDetail cancel(@PathVariable UUID id,
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestBody(required = false) DecisionRequest body) {
		return service.cancel(id, userIdResolver.resolve(userIdHeader), body == null ? null : body.comment());
	}
}
