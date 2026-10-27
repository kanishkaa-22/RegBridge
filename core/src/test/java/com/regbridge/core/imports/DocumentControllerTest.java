package com.regbridge.core.imports;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.user.UserRole;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** HTTP layer of documents: multipart upload, Problem Details for 400/409/413/415, and the safe download. */
@WebMvcTest(controllers = DocumentController.class)
@WithWebSecurity
@WithAuthenticatedUser
class DocumentControllerTest {

	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final UUID DOCUMENT = UUID.fromString("5c1e0f6a-2b3c-4d5e-8f90-a1b2c3d4e5f6");
	private static final String URL = "https://regulator.example.invalid/amendment";
	private static final byte[] BYTES = "[FICTITIOUS] amendment".getBytes(StandardCharsets.UTF_8);

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private DocumentService service;

	@Test
	void uploadPassesTheBytesAndReturns201WithLocation() throws Exception {
		ArgumentCaptor<DocumentService.Upload> upload = ArgumentCaptor.forClass(DocumentService.Upload.class);
		when(service.upload(eq(USER), upload.capture())).thenReturn(item());

		mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", "amendment.txt", "text/plain", BYTES))
						.param("sourceUrl", URL).param("retrievedAt", "2026-10-13T06:00:00Z")
						.with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/documents/" + DOCUMENT))
				.andExpect(jsonPath("$.sha256").value("9b7d"))
				.andExpect(jsonPath("$.batches").isEmpty())
				.andExpect(jsonPath("$.synthetic").value(true));
		assertThat(upload.getValue().content()).isEqualTo(BYTES);
		assertThat(upload.getValue().fileName()).isEqualTo("amendment.txt");
		assertThat(upload.getValue().retrievedAt()).isEqualTo(Instant.parse("2026-10-13T06:00:00Z"));
	}

	@Test
	void missingFilePartIs400() throws Exception {
		mvc.perform(multipart("/api/documents").param("sourceUrl", URL).with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value("Part 'file' is required."));
		verifyNoInteractions(service);
	}

	@Test
	void tooLargeAndUnsupportedAreProblemDetails() throws Exception {
		when(service.upload(eq(USER), any())).thenThrow(new DocumentTooLargeException(30_000_000, 20_971_520));
		mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", BYTES)).param("sourceUrl", URL)
						.with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isContentTooLarge())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:document-too-large"))
				.andExpect(jsonPath("$.maxBytes").value(20_971_520));

		// the servlet's own multipart limit ends up as the same problem
		when(service.upload(eq(USER), any())).thenThrow(new MaxUploadSizeExceededException(20_971_520));
		mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", BYTES)).param("sourceUrl", URL)
						.with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isContentTooLarge())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:document-too-large"));

		when(service.upload(eq(USER), any())).thenThrow(new UnsupportedDocumentFormatException("The document contains binary data."));
		mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", BYTES)).param("sourceUrl", URL)
						.with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:unsupported-document-format"))
				.andExpect(jsonPath("$.detail").value("The document contains binary data. Accepted: PDF, HTML, plain text (UTF-8)."));
	}

	@Test
	void sameBytesAgainIs409NamingTheDocument() throws Exception {
		when(service.upload(eq(USER), any())).thenThrow(new DocumentAlreadyExistsException(DOCUMENT, "9b7d", List.of()));

		mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", BYTES)).param("sourceUrl", URL)
						.with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:document-already-exists"))
				.andExpect(jsonPath("$.existingDocumentId").value(DOCUMENT.toString()));
	}

	@Test
	void downloadIsAnAttachmentThatTheBrowserMustNotSniff() throws Exception {
		byte[] html = "<!doctype html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
		when(service.content(DOCUMENT)).thenReturn(new DocumentStore.Content(html, "text/html", "circular ä.html"));

		mvc.perform(get("/api/documents/" + DOCUMENT + "/content"))
				.andExpect(status().isOk())
				.andExpect(content().contentType("text/html"))
				.andExpect(content().bytes(html))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("Content-Disposition",
						org.hamcrest.Matchers.startsWith("attachment; filename=")));
	}

	@Test
	void pagesPassTheirRangeAndPagingAndShowEachPagesTextAndSource() throws Exception {
		when(service.pages(eq(DOCUMENT), eq(2), eq(3), any())).thenReturn(new PageResponse<>(
				List.of(new DocumentPageItem(2, DocumentText.Source.text_layer, "12.3. The decision ...", true)),
				0, 20, 1, 1, false, List.of("pageNumber,asc")));

		mvc.perform(get("/api/documents/" + DOCUMENT + "/pages").param("from", "2").param("to", "3"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].pageNumber").value(2))
				.andExpect(jsonPath("$.items[0].textSource").value("text_layer"))
				.andExpect(jsonPath("$.items[0].text").value("12.3. The decision ..."))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.sort[0]").value("pageNumber,asc"));
	}

	@Test
	void aPageImageIsAPngAndAMissingPageIsAProblemDetail() throws Exception {
		byte[] png = { (byte) 0x89, 'P', 'N', 'G' };
		when(service.pageImage(DOCUMENT, 2)).thenReturn(png);
		when(service.pageImage(DOCUMENT, 9)).thenThrow(new DocumentPageNotFoundException(9, 2));
		when(service.pageImage(DOCUMENT, 1)).thenThrow(new PageImageNotAvailableException("Only PDF documents have page "
				+ "images; this one is text/plain."));

		mvc.perform(get("/api/documents/" + DOCUMENT + "/pages/2/image"))
				.andExpect(status().isOk())
				.andExpect(content().contentType("image/png"))
				.andExpect(content().bytes(png));
		mvc.perform(get("/api/documents/" + DOCUMENT + "/pages/9/image"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:document-page-not-found"))
				.andExpect(jsonPath("$.pageCount").value(2));
		mvc.perform(get("/api/documents/" + DOCUMENT + "/pages/1/image"))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:page-image-not-available"));
		mvc.perform(get("/api/documents/" + DOCUMENT + "/pages/two/image"))
				.andExpect(status().isBadRequest());
	}

	private static DocumentItem item() {
		return new DocumentItem(DOCUMENT, "9b7d", BYTES.length, "text/plain", "amendment.txt", URL,
				Instant.parse("2026-10-13T06:00:00Z"), new DocumentItem.Person(USER, "Synthetic Reviewer A"),
				Instant.parse("2026-10-13T06:01:00Z"), DocumentText.Status.extracted, 1, 1, 0, List.of(), true);
	}
}
