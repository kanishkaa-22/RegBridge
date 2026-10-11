package com.regbridge.core.impact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.impact.ImpactQueries.Filter;
import com.regbridge.core.impact.ImpactQueries.SummaryRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Service-layer unit tests for the impact report: date, window, sorting and shaping. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class ImpactServiceTest {

	/** 2026-10-10 20:00 UTC = 01:30 IST on 2026-10-11: the Indian date is already the 11th. */
	private static final Instant NOW = Instant.parse("2026-10-10T20:00:00Z");
	private static final LocalDate TODAY_IST = LocalDate.of(2026, 10, 11);

	@Mock
	private ImpactQueries queries;

	private ImpactService service;

	private final UUID oldRequirement = UUID.randomUUID();
	private final UUID newRequirement = UUID.randomUUID();

	@BeforeEach
	void setUp() {
		service = new ImpactService(queries, new BusinessDate(Clock.fixed(NOW, ZoneOffset.UTC)), 45);
	}

	@Test
	void listUsesTodayInIndiaTheConfiguredWindowAndTheFilters() {
		ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
		when(queries.items(filter.capture(), any(), any())).thenReturn(new PageImpl<>(List.of()));
		UUID regulation = UUID.randomUUID();
		UUID product = UUID.randomUUID();

		service.list(regulation, product, ImpactType.artifact_new_version, ImpactState.open, ImpactUrgency.due_soon,
				PageRequest.of(0, 20));

		assertThat(filter.getValue()).isEqualTo(new Filter(TODAY_IST, 45, regulation, product,
				ImpactType.artifact_new_version, ImpactState.open, ImpactUrgency.due_soon));
	}

	@Test
	void defaultSortIsUrgencyThenChangeDateSectionProductAndTheItemId() {
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(queries.items(any(), sort.capture(), any())).thenReturn(new PageImpl<>(List.of()));

		PageResponse<ImpactItem> page = service.list(null, null, null, null, null, PageRequest.of(0, 20));

		assertThat(sort.getValue().orderBy()).isEqualTo("order by case c.urgency when 'overdue' then 0 when 'due_soon' "
				+ "then 1 when 'upcoming' then 2 else 3 end asc, c.change_date asc, c.new_section asc, "
				+ "c.product_code asc, c.item_id asc");
		assertThat(page.sort()).containsExactly("urgency,asc", "changeDate,asc", "section,asc", "product,asc", "id,asc");
	}

	@Test
	void unknownSortKeyIs400AndNothingRuns() {
		assertThatThrownBy(() -> service.list(null, null, null, null, null, PageRequest.of(0, 20, Sort.by("progress"))))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'progress' is not allowed; use one of: urgency, changeDate, section, product, type.");
		verifyNoInteractions(queries);
	}

	@Test
	void negativeDueSoonWindowIsAConfigurationError() {
		BusinessDate date = new BusinessDate(Clock.fixed(NOW, ZoneOffset.UTC));
		assertThatThrownBy(() -> new ImpactService(queries, date, -1))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("regbridge.impact.due-soon-days");
	}

	@Test
	void requirementItemCarriesBothWordingsTheDiffAndTheCarryForwardPath() {
		UUID source = UUID.randomUUID();
		ImpactRow row = requirementRow(source, "none", "open", null);

		ImpactItem item = ImpactService.toItem(row, TODAY_IST, new HashMap<>());

		assertThat(item.id()).isEqualTo("mapping:" + source);
		assertThat(item.type()).isEqualTo(ImpactType.requirement_superseded);
		assertThat(item.urgency()).isEqualTo(ImpactUrgency.overdue);
		assertThat(item.daysUntilChange()).isEqualTo(-250);   // 2026-02-03 -> 2026-10-11
		assertThat(item.source().requirement().current()).isFalse();
		assertThat(item.target().requirement().current()).isTrue();
		assertThat(item.target().artifact().version()).isEqualTo(2);
		assertThat(item.wording().oldText()).isEqualTo("Resolve within fifteen days.");
		assertThat(item.wording().diff()).extracting(WordDiff.Segment::text)
				.containsExactly("Resolve within ", "fifteen", "fourteen", " days.");
		assertThat(item.carryForward()).isEqualTo("/api/mappings/" + source + "/carry-forward");
	}

	@Test
	void carryForwardPathOnlyWhileNothingExistsOnTheNewVersion() {
		UUID pendingMapping = UUID.randomUUID();
		assertThat(ImpactService.toItem(requirementRow(UUID.randomUUID(), "pending", "open", pendingMapping), TODAY_IST,
				new HashMap<>()).carryForward()).isNull();
		assertThat(ImpactService.toItem(requirementRow(UUID.randomUUID(), "approved", "resolved", pendingMapping),
				TODAY_IST, new HashMap<>()).carryForward()).isNull();

		UUID decision = UUID.randomUUID();
		ImpactItem notApplicable = ImpactService.toItem(applicabilityRow(decision), TODAY_IST, new HashMap<>());
		assertThat(notApplicable.id()).isEqualTo("applicability:" + decision);
		assertThat(notApplicable.source().artifact()).isNull();
		assertThat(notApplicable.target().artifact()).isNull();
		assertThat(notApplicable.carryForward()).isEqualTo("/api/applicability/" + decision + "/carry-forward");
	}

	@Test
	void artifactItemHasNoWordingAndCountsDaysUntilTheOldVersionExpires() {
		UUID source = UUID.randomUUID();
		ImpactRow row = new ImpactRow(source, "mapping", "artifact_new_version", UUID.randomUUID(), "SYN-IRA/PFD/CIR/2025/41",
				UUID.randomUUID(), "SYN-CVP", newRequirement, "Para 4.1", newRequirement, "Para 4.1", null, null,
				UUID.randomUUID(), "rate", "CVP-R06", 1, LocalDate.of(2027, 1, 1), UUID.randomUUID(), 2,
				LocalDate.of(2027, 1, 1), "Synthetic Reviewer A", Instant.parse("2025-09-15T05:30:00Z"), "none", "open",
				null, null, false, "due_soon", LocalDate.of(2027, 1, 1), true);

		ImpactItem item = ImpactService.toItem(row, TODAY_IST, new HashMap<>());

		assertThat(item.wording()).isNull();
		assertThat(item.daysUntilChange()).isEqualTo(82);
		assertThat(item.urgency()).isEqualTo(ImpactUrgency.due_soon);
		assertThat(item.source().requirement().current()).isTrue();
		assertThat(item.source().artifact().expirationDate()).isEqualTo(LocalDate.of(2027, 1, 1));
		assertThat(item.target().artifact().code()).isEqualTo("CVP-R06");
	}

	@Test
	void theDiffIsComputedOncePerWordingPairOnAPage() {
		Map<String, List<WordDiff.Segment>> cache = new HashMap<>();

		ImpactItem first = ImpactService.toItem(requirementRow(UUID.randomUUID(), "none", "open", null), TODAY_IST, cache);
		ImpactItem second = ImpactService.toItem(requirementRow(UUID.randomUUID(), "pending", "open", null), TODAY_IST, cache);

		assertThat(second.wording().diff()).isSameAs(first.wording().diff());
	}

	@Test
	void summaryAssemblesEveryCount() {
		when(queries.summary(new Filter(TODAY_IST, 45, null, null, null, null, null)))
				.thenReturn(new SummaryRow(7, 6, 1, 3, 0, 3, 1, 3, 3, 5, 1, 0, 0, 1, 4, 7));

		ImpactSummary summary = service.summary(null, null);

		assertThat(summary).isEqualTo(new ImpactSummary(TODAY_IST, 45, 7, 6, 1,
				new ImpactSummary.ByType(new ImpactSummary.StateCounts(3, 0), new ImpactSummary.StateCounts(3, 1)),
				new ImpactSummary.OpenByProgress(3, 3), new ImpactSummary.OpenByUrgency(5, 1, 0, 0),
				new ImpactSummary.Changes(1, 4), 7));
	}

	private ImpactRow requirementRow(UUID source, String progress, String state, UUID decisionMapping) {
		return new ImpactRow(source, "mapping", "requirement_superseded", UUID.randomUUID(), "SYN-IRA/REG/2025/03",
				UUID.randomUUID(), "SYN-ECP", oldRequirement, "Regulation 11(3)", newRequirement, "Regulation 11(3)",
				"Resolve within fifteen days.", "Resolve within fourteen days.",
				UUID.randomUUID(), "form", "ECP-W01", 1, LocalDate.of(2026, 4, 1), UUID.randomUUID(), 2,
				LocalDate.of(2026, 4, 1), "Synthetic Reviewer B", Instant.parse("2025-06-12T05:30:00Z"), progress, state,
				decisionMapping, null, false, "overdue", LocalDate.of(2026, 2, 3), true);
	}

	private ImpactRow applicabilityRow(UUID decision) {
		return new ImpactRow(decision, "applicability", "requirement_superseded", UUID.randomUUID(), "SYN-IRA/REG/2025/03",
				UUID.randomUUID(), "SYN-CVP", oldRequirement, "Regulation 11(3)", newRequirement, "Regulation 11(3)",
				"Resolve within fifteen days.", "Resolve within fourteen days.",
				null, null, null, null, null, null, null, null, "Synthetic Reviewer B",
				Instant.parse("2025-06-12T05:30:00Z"), "none", "open", null, null, false, "overdue",
				LocalDate.of(2026, 2, 3), true);
	}
}
