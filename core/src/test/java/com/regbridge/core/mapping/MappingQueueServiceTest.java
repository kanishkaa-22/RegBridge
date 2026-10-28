package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class MappingQueueServiceTest {

	static final UUID REQUIREMENT_ID = UUID.fromString("e1e00000-0000-4000-8000-000000000001");
	static final UUID ARTIFACT_ID = UUID.fromString("e2e00000-0000-4000-8000-000000000002");


	private static final UUID RUN = UUID.fromString("1c963ffd-35d6-5461-98de-c637a4eaa5c2");

	private static final String VERBATIM = "[FICTITIOUS TEXT FOR TESTING] Where a survey is required, "
			+ "the insurer shall appoint a surveyor within seventy-two hours of the intimation of the claim.";

	private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);

	@Mock
	private MappingQueries mappingQueries;

	@InjectMocks
	private MappingQueueService service;

	@Test
	void mapsFlatRowIntoNestedItem() {
		UUID id = UUID.randomUUID();
		MappingQueueRow row = new MappingQueueRow(id, MappingStatus.pending, MappingOrigin.ai_suggested,
				new BigDecimal("0.870"), null, null, null,
				"SYN-IRA/REG/2025/03", "Regulation 14(2)", VERBATIM, null, true,
				"SYN-CVP", ArtifactType.guideline, "CVP-G01", 1, "Motor Claims Survey and Settlement Guideline", true,
				"Synthetic AI service", null, null, "CVP-G01 requires a surveyor within 72 hours.",
				new String[] {"number_mismatch: 72 hours vs 3 days"}, RUN, "synthetic-mapper", "0.1", REQUIREMENT_ID, ARTIFACT_ID, null);
		givenQueue(MappingStatus.pending, List.of(row));

		PageResponse<MappingQueueItem> page = service.listByStatus(MappingStatus.pending, FIRST_PAGE);

		assertThat(page.items()).singleElement().satisfies(item -> {
			assertThat(item.id()).isEqualTo(id);
			assertThat(item.requirement().id()).isEqualTo(REQUIREMENT_ID);
			assertThat(item.artifact().id()).isEqualTo(ARTIFACT_ID);
			assertThat(item.status()).isEqualTo(MappingStatus.pending);
			assertThat(item.origin()).isEqualTo(MappingOrigin.ai_suggested);
			assertThat(item.confidence()).isEqualByComparingTo("0.870");
			assertThat(item.confidence().scale()).isEqualTo(3);
			assertThat(item.reviewerName()).isNull();
			assertThat(item.reviewedAt()).isNull();
			assertThat(item.comment()).isNull();
			assertThat(item.synthetic()).isTrue();
			assertThat(item.rationale()).isEqualTo("CVP-G01 requires a surveyor within 72 hours.");
			assertThat(item.flags()).containsExactly("number_mismatch: 72 hours vs 3 days");
			assertThat(item.suggestion()).isEqualTo(new MappingQueueItem.SuggestionRef(RUN, "synthetic-mapper", "0.1"));

			assertThat(item.requirement().regulationCitation()).isEqualTo("SYN-IRA/REG/2025/03");
			assertThat(item.requirement().section()).isEqualTo("Regulation 14(2)");
			assertThat(item.requirement().verbatimText()).isSameAs(VERBATIM); // passed through, never altered
			assertThat(item.requirement().current()).isTrue();

			assertThat(item.artifact().productCode()).isEqualTo("SYN-CVP");
			assertThat(item.artifact().type()).isEqualTo(ArtifactType.guideline);
			assertThat(item.artifact().code()).isEqualTo("CVP-G01");
			assertThat(item.artifact().version()).isEqualTo(1);
			assertThat(item.artifact().title()).isEqualTo("Motor Claims Survey and Settlement Guideline");
		});
	}

	@Test
	void carriesReviewDecisionAndSupersededFlag() {
		Instant reviewedAt = Instant.parse("2026-09-20T06:30:00Z");
		MappingQueueRow row = new MappingQueueRow(UUID.randomUUID(), MappingStatus.rejected,
				MappingOrigin.ai_suggested, new BigDecimal("0.610"),
				"Synthetic Reviewer", reviewedAt, "Artifact covers a different obligation.",
				"SYN-IRA/REG/2025/01", "Para 4.1", "old wording", null, false,
				"SYN-ECP", ArtifactType.form, "ECP-F02", 2, "Proposal Form", false,
				"Synthetic Reviewer B", "Manual: proposal form asks for the grievance contact.", null, null, null, null,
				null, null, REQUIREMENT_ID, ARTIFACT_ID, null);
		givenQueue(MappingStatus.rejected, List.of(row));

		MappingQueueItem item = service.listByStatus(MappingStatus.rejected, FIRST_PAGE).items().getFirst();

		assertThat(item.reviewerName()).isEqualTo("Synthetic Reviewer");
		assertThat(item.reviewedAt()).isEqualTo(reviewedAt);
		assertThat(item.comment()).isEqualTo("Artifact covers a different obligation.");
		assertThat(item.requirement().current()).isFalse();
		assertThat(item.artifact().version()).isEqualTo(2);
		assertThat(item.synthetic()).isFalse();
		assertThat(item.createdByName()).isEqualTo("Synthetic Reviewer B");
		assertThat(item.note()).isEqualTo("Manual: proposal form asks for the grievance contact.");
	}

	@Test
	void keepsQueryOrder() {
		givenQueue(MappingStatus.pending, List.of(rowWithSection("Regulation 1"), rowWithSection("Regulation 2")));

		assertThat(service.listByStatus(MappingStatus.pending, FIRST_PAGE).items())
				.extracting(item -> item.requirement().section())
				.containsExactly("Regulation 1", "Regulation 2");
	}

	@Test
	void defaultSortIsOldestFirstThenHighestConfidenceThenId() {
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(mappingQueries.queue(eq(MappingStatus.pending), isNull(), sort.capture(), any()))
				.thenReturn(new PageImpl<>(List.of(), FIRST_PAGE, 0));

		PageResponse<MappingQueueItem> page = service.listByStatus(MappingStatus.pending, FIRST_PAGE);

		assertThat(sort.getValue().orderBy())
				.isEqualTo("order by m.createdAt asc, m.confidence desc nulls last, m.id asc");
		assertThat(page.sort()).containsExactly("createdAt,asc", "confidence,desc", "id,asc");
	}

	@Test
	void unknownSortKeyIs400AndNoQueryRuns() {
		Pageable bad = PageRequest.of(0, 20, Sort.by("comment"));

		assertThatThrownBy(() -> service.listByStatus(MappingStatus.pending, bad))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'comment' is not allowed; use one of: createdAt, confidence, reviewedAt, uncertainty.");
		verifyNoInteractions(mappingQueries);
	}

	@Test
	void pageMetadataComesFromTheQueryPage() {
		givenQueue(MappingStatus.pending, List.of(rowWithSection("Regulation 1")), PageRequest.of(2, 1), 18);

		PageResponse<MappingQueueItem> page = service.listByStatus(MappingStatus.pending, PageRequest.of(2, 1));

		assertThat(page.page()).isEqualTo(2);
		assertThat(page.size()).isEqualTo(1);
		assertThat(page.totalItems()).isEqualTo(18);
		assertThat(page.totalPages()).isEqualTo(18);
		assertThat(page.hasNext()).isTrue();
	}

	@Test
	void emptyPageHasEmptyItemsNotNull() {
		givenQueue(MappingStatus.rejected, List.of());

		PageResponse<MappingQueueItem> page = service.listByStatus(MappingStatus.rejected, FIRST_PAGE);

		assertThat(page.items()).isNotNull().isEmpty();
		assertThat(page.totalItems()).isZero();
		assertThat(page.hasNext()).isFalse();
	}

	@Test
	void listForRequirementMapsEveryRow() {
		UUID requirementId = UUID.randomUUID();
		when(mappingQueries.forRequirement(requirementId))
				.thenReturn(List.of(rowWithSection("Regulation 1"), rowWithSection("Regulation 1")));

		assertThat(service.listForRequirement(requirementId)).hasSize(2);
		verify(mappingQueries).forRequirement(requirementId);
	}

	@Test
	void listForArtifactMapsEveryRow() {
		UUID artifactId = UUID.randomUUID();
		when(mappingQueries.forArtifact(artifactId)).thenReturn(List.of(rowWithSection("Regulation 8(2)")));

		assertThat(service.listForArtifact(artifactId)).singleElement()
				.satisfies(item -> assertThat(item.requirement().section()).isEqualTo("Regulation 8(2)"));
		verify(mappingQueries).forArtifact(artifactId);
	}

	private void givenQueue(MappingStatus status, List<MappingQueueRow> rows) {
		givenQueue(status, rows, FIRST_PAGE, rows.size());
	}

	private void givenQueue(MappingStatus status, List<MappingQueueRow> rows, Pageable pageable, long total) {
		when(mappingQueries.queue(eq(status), isNull(), any(), any())).thenReturn(new PageImpl<>(rows, pageable, total));
	}

	private static MappingQueueRow rowWithSection(String section) {
		return new MappingQueueRow(UUID.randomUUID(), MappingStatus.pending, MappingOrigin.ai_suggested,
				new BigDecimal("0.800"), null, null, null,
				"SYN-IRA/REG/2025/03", section, "text", null, true,
				"SYN-CGL", ArtifactType.rule, "CGL-R01", 1, "Rule", true, "Synthetic AI service", null, null, "x", null, RUN, "synthetic-mapper", "0.1", REQUIREMENT_ID, ARTIFACT_ID, null);
	}

	@Test
	void flagFilterIsTrimmedAndBlankOrTooLongIs400WithoutAQuery() {
		when(mappingQueries.queue(eq(MappingStatus.pending), eq("audit"), any(), any()))
				.thenReturn(new PageImpl<>(List.of(), FIRST_PAGE, 0));

		service.listByStatus(MappingStatus.pending, "  audit ", FIRST_PAGE);

		verify(mappingQueries).queue(eq(MappingStatus.pending), eq("audit"), any(), any());
		assertThatThrownBy(() -> service.listByStatus(MappingStatus.pending, "   ", FIRST_PAGE))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Parameter 'flag' must be 1 to 200 characters (a flag prefix, e.g. audit).");
		assertThatThrownBy(() -> service.listByStatus(MappingStatus.pending, "a".repeat(201), FIRST_PAGE))
				.isInstanceOf(InvalidInputException.class);
		verifyNoMoreInteractions(mappingQueries);
	}
}
