package com.regbridge.core.imports;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import com.regbridge.core.common.auth.DevAuthUserIdResolver;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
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
	private final DevAuthUserIdResolver userIdResolver;

	public DocumentController(DocumentService service, DevAuthUserIdResolver userIdResolver) {
		this.service = service;
		this.userIdResolver = userIdResolver;
	}

	/**
	 * POST /api/documents, multipart: file (required), sourceUrl (required), retrievedAt (optional, ISO-8601,
	 * default now). 201 with Location; 409 if the same bytes are already stored; 413 too large; 415 format.
	 */
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<DocumentItem> upload(
			@RequestHeader(name = DevAuthUserIdResolver.HEADER, required = false) String userIdHeader,
			@RequestPart("file") MultipartFile file, @RequestParam(required = false) String sourceUrl,
			@RequestParam(required = false) Instant retrievedAt) {
		UUID userId = userIdResolver.resolve(userIdHeader);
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

	private static byte[] bytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
