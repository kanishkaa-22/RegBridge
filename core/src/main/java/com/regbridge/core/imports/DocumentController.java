package com.regbridge.core.imports;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.security.AuthenticatedUser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Regulation documents: upload (multipart), metadata, and the stored bytes as a download. */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

	private final DocumentService service;

	public DocumentController(DocumentService service) {
		this.service = service;
	}

	/**
	 * POST /api/documents, multipart: file (required), sourceUrl (required), retrievedAt (optional, ISO-8601,
	 * default now). 201 with Location; 409 if the same bytes are already stored; 413 too large; 415 format.
	 */
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<DocumentItem> upload(
			@AuthenticationPrincipal AuthenticatedUser user,
			@RequestPart("file") MultipartFile file, @RequestParam(required = false) String sourceUrl,
			@RequestParam(required = false) Instant retrievedAt) {
		UUID userId = user.id();
		DocumentItem created = service.upload(userId,
				new DocumentService.Upload(bytes(file), file.getOriginalFilename(), sourceUrl, retrievedAt));
		return ResponseEntity
				.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(created.id()).toUri())
				.body(created);
	}

	/** GET /api/documents/{id}: metadata and the batches that use it. */
	@GetMapping("/{id}")
	public DocumentItem get(@PathVariable UUID id) {
		return service.get(id);
	}

	/**
	 * GET /api/documents/{id}/content: the stored bytes, always as an attachment with nosniff, so a stored HTML
	 * page can never run in the browser.
	 */
	@GetMapping("/{id}/content")
	public ResponseEntity<byte[]> content(@PathVariable UUID id) {
		DocumentStore.Content content = service.content(id);
		String name = content.fileName() != null ? content.fileName() : "document-" + id;
		return ResponseEntity.ok()
				.contentType(MediaType.parseMediaType(content.contentType()))
				.contentLength(content.bytes().length)
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
				.header("X-Content-Type-Options", "nosniff")
				.body(content.bytes());
	}

	/**
	 * GET /api/documents/{id}/pages?from=&to=&page=&size=&sort=pageNumber,asc: the document's extracted text, page by
	 * page (people and the AI service, which proposes import sections from it). 404 unknown document.
	 */
	@GetMapping("/{id}/pages")
	public PageResponse<DocumentPageItem> pages(@PathVariable UUID id, @RequestParam(required = false) Integer from,
			@RequestParam(required = false) Integer to, Pageable pageable) {
		return service.pages(id, from, to, pageable);
	}

	/**
	 * GET /api/documents/{id}/pages/{page}/image: one page of a stored PDF as a PNG, for comparing proposed text with
	 * the page as printed. 404 unknown document or page; 422 not a PDF, printing forbidden by the PDF, or unreadable.
	 */
	@GetMapping(value = "/{id}/pages/{page}/image", produces = MediaType.IMAGE_PNG_VALUE)
	public ResponseEntity<byte[]> pageImage(@PathVariable UUID id, @PathVariable int page) {
		return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(service.pageImage(id, page));
	}

	private static byte[] bytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
