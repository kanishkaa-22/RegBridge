package com.regbridge.core.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class MappingQueueServiceTest {

	private static final String VERBATIM = "[FICTITIOUS TEXT FOR TESTING] Where a survey is required, "
			+ "the insurer shall appoint a surveyor within seventy-two hours of the intimation of the claim.";

	@Mock
	private MappingRepository mappingRepository;

	@InjectMocks
	private MappingQueueService service;

	@Test
	void mapsFlatRowIntoNestedItem() {
		UUID id = UUID.randomUUID();
		MappingQueueRow row = new MappingQueueRow(id, MappingStatus.pending, MappingOrigin.ai_suggested,
				new BigDecimal("0.870"), null, null, null,
				"SYN-IRA/REG/2025/03", "Regulation 14(2)", VERBATIM, true,
				"SYN-CVP", ArtifactType.guideline, "CVP-G01", 1, "Motor Claims Survey and Settlement Guideline");
		when(mappingRepository.findQueueByStatus(MappingStatus.pending)).thenReturn(List.of(row));

		List<MappingQueueItem> items = service.listByStatus(MappingStatus.pending);

		assertThat(items).singleElement().satisfies(item -> {
			assertThat(item.id()).isEqualTo(id);
			assertThat(item.status()).isEqualTo(MappingStatus.pending);
			assertThat(item.origin()).isEqualTo(MappingOrigin.ai_suggested);
			assertThat(item.confidence()).isEqualByComparingTo("0.870");
			assertThat(item.confidence().scale()).isEqualTo(3);
			assertThat(item.reviewerName()).isNull();
			assertThat(item.reviewedAt()).isNull();
			assertThat(item.comment()).isNull();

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
				"SYN-IRA/REG/2025/01", "Para 4.1", "old wording", false,
				"SYN-ECP", ArtifactType.form, "ECP-F02", 2, "Proposal Form");
		when(mappingRepository.findQueueByStatus(MappingStatus.rejected)).thenReturn(List.of(row));

		MappingQueueItem item = service.listByStatus(MappingStatus.rejected).getFirst();

		assertThat(item.reviewerName()).isEqualTo("Synthetic Reviewer");
		assertThat(item.reviewedAt()).isEqualTo(reviewedAt);
		assertThat(item.comment()).isEqualTo("Artifact covers a different obligation.");
		assertThat(item.requirement().current()).isFalse();
		assertThat(item.artifact().version()).isEqualTo(2);
	}

	@Test
	void keepsRepositoryOrder() {
		MappingQueueRow first = rowWithSection("Regulation 1");
		MappingQueueRow second = rowWithSection("Regulation 2");
		when(mappingRepository.findQueueByStatus(MappingStatus.pending)).thenReturn(List.of(first, second));

		assertThat(service.listByStatus(MappingStatus.pending))
				.extracting(item -> item.requirement().section())
				.containsExactly("Regulation 1", "Regulation 2");
	}

	@Test
	void passesRequestedStatusToRepositoryOnce() {
		when(mappingRepository.findQueueByStatus(MappingStatus.approved)).thenReturn(List.of());

		service.listByStatus(MappingStatus.approved);

		verify(mappingRepository).findQueueByStatus(MappingStatus.approved);
		verifyNoMoreInteractions(mappingRepository);
	}

	@Test
	void returnsEmptyListWhenNothingMatches() {
		when(mappingRepository.findQueueByStatus(MappingStatus.rejected)).thenReturn(List.of());

		assertThat(service.listByStatus(MappingStatus.rejected)).isNotNull().isEmpty();
	}

	private static MappingQueueRow rowWithSection(String section) {
		return new MappingQueueRow(UUID.randomUUID(), MappingStatus.pending, MappingOrigin.ai_suggested,
				new BigDecimal("0.800"), null, null, null,
				"SYN-IRA/REG/2025/03", section, "text", true,
				"SYN-CGL", ArtifactType.rule, "CGL-R01", 1, "Rule");
	}
}
