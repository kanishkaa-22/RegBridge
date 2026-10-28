package com.regbridge.core.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.impact.WordDiff;
import com.regbridge.core.mapping.MappingQueueItem;
import com.regbridge.core.mapping.MappingQueueService;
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
class RequirementServiceTest {

	private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);
	private static final String VERBATIM = "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance.";

	@Mock
	private RequirementQueries queries;

	@Mock
	private MappingQueueService mappingQueueService;

	@InjectMocks
	private RequirementService service;

	@Test
	void withoutQIsThePlainListSortedByCitationThenSection() {
		UUID regulationId = UUID.randomUUID();
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(queries.list(eq(regulationId), eq(true), sort.capture(), any())).thenReturn(new PageImpl<>(List.of()));

		PageResponse<RequirementListItem> page = service.list(regulationId, true, null, FIRST_PAGE);

		assertThat(sort.getValue().orderBy()).isEqualTo("order by g.citation asc, r.section asc, r.id asc");
		assertThat(page.sort()).containsExactly("citation,asc", "section,asc", "id,asc");
		verify(queries, never()).search(any(), any(), anyBoolean(), any(), any());
	}

	@Test
	void blankQIsNoSearch() {
		when(queries.list(any(), anyBoolean(), any(), any())).thenReturn(new PageImpl<>(List.of()));

		service.list(null, true, "   ", FIRST_PAGE);

		verify(queries, never()).search(any(), any(), anyBoolean(), any(), any());
	}

	@Test
	void qIsTrimmedAndSearchedByRankBestFirst() {
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(queries.search(eq("claim survey"), any(), eq(false), sort.capture(), any()))
				.thenReturn(new PageImpl<>(List.of()));

		PageResponse<RequirementListItem> page = service.list(null, false, "  claim survey ", FIRST_PAGE);

		assertThat(sort.getValue().orderBy()).isEqualTo("order by rank desc, r.id asc");
		assertThat(page.sort()).containsExactly("rank,desc", "id,asc");
	}

	@Test
	void rankIsOnlyASortKeyWhenSearching() {
		Pageable byRank = PageRequest.of(0, 20, Sort.by("rank"));

		assertThatThrownBy(() -> service.list(null, true, null, byRank))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'rank' is not allowed; use one of: citation, section, retrievalDate.");
	}

	@Test
	void qOverTheLimitIs400AndNothingRuns() {
		String tooLong = "a".repeat(RequirementService.MAX_QUERY_LENGTH + 1);

		assertThatThrownBy(() -> service.list(null, true, tooLong, FIRST_PAGE))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Parameter 'q' has 201 characters; the maximum is 200.");
		verifyNoInteractions(queries);
	}

	@Test
	void detailPassesTheVerbatimTextHistoryAndMappingsThroughUnchanged() {
		UUID id = UUID.randomUUID();
		UUID older = UUID.randomUUID();
		RequirementDetailRow row = new RequirementDetailRow(id, "Regulation 11(3)", VERBATIM, null, "Source", "https://x.invalid",
				Instant.EPOCH, true, older, true, UUID.randomUUID(), "SYN-IRA/REG/2025/03", "Regulations",
				"regulations", "SYN-IRA", true);
		List<RequirementDetail.Version> history = List.of(
				new RequirementDetail.Version(older, "Regulation 11(3)", "old wording", false, null, Instant.EPOCH, true,
						List.of()),
				new RequirementDetail.Version(id, "Regulation 11(3)", VERBATIM, true, older, Instant.EPOCH, true,
						List.of()));
		List<MappingQueueItem> mappings = List.of();
		when(queries.findDetail(id)).thenReturn(Optional.of(row));
		when(queries.history(id)).thenReturn(history);
		when(mappingQueueService.listForRequirement(id)).thenReturn(mappings);

		RequirementDetail detail = service.detail(id);

		assertThat(detail.verbatimText()).isSameAs(VERBATIM);   // never altered
		assertThat(detail.supersedesId()).isEqualTo(older);
		assertThat(detail.regulation().citation()).isEqualTo("SYN-IRA/REG/2025/03");
		assertThat(detail.regulation().regulatorCode()).isEqualTo("SYN-IRA");
		// the same versions, in order, texts untouched; each but the first with its diff from the one before
		assertThat(detail.versions()).extracting(RequirementDetail.Version::id).containsExactly(older, id);
		assertThat(detail.versions().get(1).verbatimText()).isSameAs(VERBATIM);
		assertThat(detail.versions().get(0).changesFromPrevious()).isEmpty();
		assertThat(detail.versions().get(1).changesFromPrevious()).isEqualTo(WordDiff.diff("old wording", VERBATIM));
		assertThat(detail.mappings()).isSameAs(mappings);
		assertThat(detail.synthetic()).isTrue();
	}

	@Test
	void unknownRequirementIs404AndNothingElseRuns() {
		UUID id = UUID.randomUUID();
		when(queries.findDetail(id)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.detail(id))
				.isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No requirement with id " + id + ".");
		verify(queries, never()).history(any());
		verifyNoInteractions(mappingQueueService);
	}
}
