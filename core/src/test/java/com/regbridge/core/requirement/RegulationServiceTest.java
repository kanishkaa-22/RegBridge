package com.regbridge.core.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.requirement.RegulationDetail.RequirementSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class RegulationServiceTest {

	@Mock
	private RegulationQueries queries;

	@InjectMocks
	private RegulationService service;

	@Test
	void blankFiltersMeanNoFilterAndValuesAreTrimmed() {
		when(queries.list(eq("SYN-IRA"), isNull(), any(), any())).thenReturn(new PageImpl<>(List.of()));

		PageResponse<RegulationListItem> page = service.list("  SYN-IRA ", "   ", PageRequest.of(0, 20));

		verify(queries).list(eq("SYN-IRA"), isNull(), any(), any());
		assertThat(page.sort()).containsExactly("citation,asc", "id,asc");
	}

	@Test
	void detailCombinesTheRowTheRegulatorAndTheRequirementSummaries() {
		UUID id = UUID.randomUUID();
		RegulationDetailRow row = new RegulationDetailRow(id, "SYN-IRA/REG/2025/03", "Policyholder Regulations",
				"regulations", LocalDate.of(2025, 3, 15), LocalDate.of(2025, 4, 1), null, "https://example.invalid",
				true, "SYN-IRA", "Synthetic Insurance Regulatory Authority", "IN", true);
		List<RequirementSummary> requirements = List.of(
				new RequirementSummary(UUID.randomUUID(), "Regulation 11(3)", false, Instant.EPOCH, true),
				new RequirementSummary(UUID.randomUUID(), "Regulation 11(3)", true, Instant.EPOCH, true));
		when(queries.findDetail(id)).thenReturn(Optional.of(row));
		when(queries.requirementsOf(id)).thenReturn(requirements);

		RegulationDetail detail = service.detail(id);

		assertThat(detail.citation()).isEqualTo("SYN-IRA/REG/2025/03");
		assertThat(detail.docType()).isEqualTo("regulations");
		assertThat(detail.repealedDate()).isNull();
		assertThat(detail.synthetic()).isTrue();
		assertThat(detail.regulator().code()).isEqualTo("SYN-IRA");
		assertThat(detail.regulator().jurisdiction()).isEqualTo("IN");
		assertThat(detail.requirements()).isSameAs(requirements);
	}

	@Test
	void unknownRegulationIs404AndRequirementsAreNotQueried() {
		UUID id = UUID.randomUUID();
		when(queries.findDetail(id)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.detail(id))
				.isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No regulation with id " + id + ".");
		verify(queries).findDetail(id);
		verifyNoMoreInteractions(queries);
	}
}
