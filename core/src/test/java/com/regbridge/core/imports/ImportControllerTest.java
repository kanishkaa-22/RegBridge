package com.regbridge.core.imports;

import static com.regbridge.core.testsupport.TestAuth.as;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer of imports: body binding ("new" flag), 201 + Location, decisions, JSON shape and errors. */
@WebMvcTest(controllers = ImportController.class)
@WithWebSecurity
@WithAuthenticatedUser
class ImportControllerTest {

	private static final UUID USER = UUID.fromString("17708d35-ebe2-5b24-afac-8dc575a1db47");
	private static final UUID BATCH = UUID.fromString("b3a0c1d2-0000-4000-8000-000000000001");
	private static final UUID ITEM = UUID.fromString("00000000-0000-0000-0000-0000000000a7");
	private static final UUID DOCUMENT = UUID.fromString("5c1e0f6a-2b3c-4d5e-8f90-a1b2c3d4e5f6");
	private static final UUID REGULATION = UUID.fromString("43c93915-b842-5a47-9e3d-bba5be953471");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ImportService service;

	@MockitoBean
	private ImportReadService reads;

	@Test
	void createBindsTheBodyIncludingTheNewFlagAndReturns201() throws Exception {
		ArgumentCaptor<CreateImportRequest> request = ArgumentCaptor.forClass(CreateImportRequest.class);
		when(service.create(eq(USER), request.capture())).thenReturn(detail(ImportStatus.pending));

		mvc.perform(post("/api/imports").with(as(USER, UserRole.reviewer)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"documentId": "%s", "regulationId": "%s",
								 "items": [{"section": "Regulation 11(1)", "verbatimText": "two days", "page": 7},
								           {"section": "Regulation 11(4)", "verbatimText": "quarterly", "new": true}],
								 "retireSections": ["Regulation 14(5)"]}""".formatted(DOCUMENT, REGULATION)))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "http://localhost/api/imports/" + BATCH))
				.andExpect(jsonPath("$.status").value("pending"))
				.andExpect(jsonPath("$.counts.new").value(1))
				.andExpect(jsonPath("$.items[0].action").value("changed"))
				.andExpect(jsonPath("$.items[0].diff[0].op").value("delete"))
				.andExpect(jsonPath("$.items[1].action").value("new"))
				.andExpect(jsonPath("$.newCoverageCells").value(3));
		CreateImportRequest body = request.getValue();
		assertThat(body.items()).extracting(CreateImportRequest.Item::forceNew).containsExactly(null, true);
		assertThat(body.items().getFirst().page()).isEqualTo(7);
		assertThat(body.retireSections()).containsExactly("Regulation 14(5)");
	}

	@Test
	void decisionsPassTheirComment() throws Exception {
		when(service.confirm(BATCH, USER, null, List.of())).thenReturn(detail(ImportStatus.confirmed));
		when(service.reject(BATCH, USER, "Page 8 differs.")).thenReturn(detail(ImportStatus.rejected));
		when(service.cancel(BATCH, USER, null)).thenReturn(detail(ImportStatus.cancelled));

		mvc.perform(post("/api/imports/" + BATCH + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("confirmed"));
		mvc.perform(post("/api/imports/" + BATCH + "/reject").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Page 8 differs.\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("rejected"));
		mvc.perform(post("/api/imports/" + BATCH + "/cancel").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("cancelled"));
	}

	@Test
	void confirmPassesTheSignOffsAndTheDetailShowsEachItemsVerbatimCheck() throws Exception {
		List<ImportService.SignOff> signOffs = List.of(new ImportService.SignOff(ITEM, "Compared with page 7: the same."));
		when(service.confirm(BATCH, USER, "ok", signOffs)).thenReturn(detail(ImportStatus.confirmed));

		mvc.perform(post("/api/imports/" + BATCH + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"comment\":\"ok\",\"signOffs\":[{\"itemId\":\"" + ITEM
								+ "\",\"reason\":\"Compared with page 7: the same.\"}]}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.document.textExtraction").value("extracted"))
				.andExpect(jsonPath("$.document.pageCount").value(1))
				.andExpect(jsonPath("$.items[0].id").value(ITEM.toString()))
				.andExpect(jsonPath("$.items[0].verbatim.status").value("found"))
				.andExpect(jsonPath("$.items[0].verbatim.pageTo").value(7))
				.andExpect(jsonPath("$.items[1].verbatim.status").value("not_found"))
				.andExpect(jsonPath("$.items[1].verbatim.signOff").isEmpty());
	}

	@Test
	void aMissingSignOffIsA422NamingTheSections() throws Exception {
		when(service.confirm(BATCH, USER, null, List.of()))
				.thenThrow(new VerbatimSignOffMissingException(BATCH, List.of("Regulation 11(4)")));
		mvc.perform(post("/api/imports/" + BATCH + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:verbatim-sign-off-missing"))
				.andExpect(jsonPath("$.sections[0]").value("Regulation 11(4)"));
	}

	@Test
	void listPassesFilters() throws Exception {
		when(reads.list(eq(new ImportQueries.Filter(ImportStatus.pending, REGULATION, null)), any()))
				.thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, false, List.of("createdAt,desc", "id,asc")));

		mvc.perform(get("/api/imports").param("status", "pending").param("regulationId", REGULATION.toString()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sort[0]").value("createdAt,desc"));
		verify(reads).list(eq(new ImportQueries.Filter(ImportStatus.pending, REGULATION, null)), any());
	}

	@Test
	void errorsAreProblemDetails() throws Exception {
		when(service.confirm(eq(BATCH), eq(USER), isNull(), eq(List.of())))
				.thenThrow(new ImportStaleException(BATCH, List.of("Regulation 11(1)")));
		when(service.create(eq(USER), any())).thenThrow(new ImportPendingExistsException("Regulation X", BATCH));

		mvc.perform(post("/api/imports/" + BATCH + "/confirm").with(as(USER, UserRole.reviewer)).with(csrf()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:import-stale"))
				.andExpect(jsonPath("$.sections[0]").value("Regulation 11(1)"));
		mvc.perform(post("/api/imports").with(as(USER, UserRole.reviewer)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.pendingBatchId").value(BATCH.toString()));
	}

	@Test
	void unknownStatusIs400() throws Exception {
		mvc.perform(get("/api/imports").param("status", "approved"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(
						"Parameter 'status' must be one of: pending, confirmed, rejected, cancelled; got 'approved'."));
		verifyNoInteractions(reads);
	}

	private static ImportBatchDetail detail(ImportStatus status) {
		return new ImportBatchDetail(BATCH, status, "new_version", "manual",
				new ImportBatchDetail.RegulationRef(REGULATION, "SYN-IRA/REG/2025/03", "[FICTITIOUS] Regulations"), null,
				new ImportBatchDetail.DocumentRef(DOCUMENT, "9b7d", "a.txt", "text/plain", 20, "https://x.invalid/a",
						DocumentText.Status.extracted, 1),
				new ImportBatchDetail.Person(USER, "Synthetic Reviewer A"), Instant.parse("2026-10-13T06:00:00Z"),
				null, null, null, null, new ImportBatchDetail.Counts(1, 1, 0, 0), 3,
				List.of(new ImportBatchDetail.Item(ITEM, 1, "Regulation 11(1)", ImportItemAction.changed, 7, "manual", null,
								"two days", new ImportBatchDetail.SectionRef(UUID.randomUUID(), "Regulation 11(1)", true),
								WordDiff.diff("three days", "two days"), new ImportBatchDetail.ImpactPreview(1, 0, 1), null,
								new ImportBatchDetail.Verbatim(VerbatimCheck.Status.found, 7, false, null, null), null, null, List.of()),
						new ImportBatchDetail.Item(UUID.randomUUID(), 2, "Regulation 11(4)", ImportItemAction.new_, null,
								"manual", null, "quarterly", null, null, null, null,
								new ImportBatchDetail.Verbatim(VerbatimCheck.Status.not_found, null, false,
										"Not in the document's text, not even its beginning: check the section and the document.",
										null), null, null, List.of())),
				List.of(), true);
	}
}
