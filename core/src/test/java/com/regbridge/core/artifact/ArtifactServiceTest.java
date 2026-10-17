package com.regbridge.core.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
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

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class ArtifactServiceTest {

	private static final String ATTRIBUTES = "{\"rows\": [{\"zone\": \"A\", \"rate_pct\": 1.664}]}";

	@Mock
	private ArtifactQueries queries;

	@Mock
	private MappingQueueService mappingQueueService;

	@InjectMocks
	private ArtifactService service;

	@Test
	void filtersReachTheQueryAndDefaultSortIsProductTypeCodeVersion() {
		UUID product = UUID.randomUUID();
		LocalDate day = LocalDate.of(2026, 4, 1);
		ArgumentCaptor<SortOptions.Resolved> sort = ArgumentCaptor.forClass(SortOptions.Resolved.class);
		when(queries.list(eq(product), eq(ArtifactType.rate), eq(day), eq(false), sort.capture(), any()))
				.thenReturn(new PageImpl<>(List.of()));

		PageResponse<ArtifactListItem> page = service.list(product, ArtifactType.rate, day, PageRequest.of(0, 20));

		assertThat(sort.getValue().orderBy())
				.isEqualTo("order by p.code asc, a.type asc, a.artifactCode asc, a.version asc, a.id asc");
		assertThat(page.sort()).containsExactly("productCode,asc", "type,asc", "code,asc", "version,asc", "id,asc");
	}

	@Test
	void detailUsesTheRowsCodeForVersionsAndPassesAttributesThroughUnchanged() {
		UUID id = UUID.randomUUID();
		UUID product = UUID.randomUUID();
		ArtifactDetailRow row = new ArtifactDetailRow(id, product, "SYN-CGL", "Commercial General Liability",
				ArtifactType.rate, "CGL-R01", 2, "Base Rates", "SYNTHETIC SAMPLE", ATTRIBUTES, null,
				LocalDate.of(2026, 4, 1), null, true);
		List<ArtifactDetail.Version> versions = List.of(
				new ArtifactDetail.Version(UUID.randomUUID(), 1, "Base Rates", LocalDate.of(2024, 4, 1),
						LocalDate.of(2026, 4, 1), true),
				new ArtifactDetail.Version(id, 2, "Base Rates", LocalDate.of(2026, 4, 1), null, true));
		List<MappingQueueItem> mappings = List.of();
		when(queries.findDetail(id)).thenReturn(Optional.of(row));
		when(queries.versionsOf(product, ArtifactType.rate, "CGL-R01")).thenReturn(versions);
		when(mappingQueueService.listForArtifact(id)).thenReturn(mappings);

		ArtifactDetail detail = service.detail(id);

		assertThat(detail.attributes()).isSameAs(ATTRIBUTES);   // raw JSON, never re-encoded
		assertThat(detail.body()).isEqualTo("SYNTHETIC SAMPLE");
		assertThat(detail.productCode()).isEqualTo("SYN-CGL");
		assertThat(detail.versions()).isSameAs(versions);
		assertThat(detail.mappings()).isSameAs(mappings);
		assertThat(detail.expirationDate()).isNull();
	}

	@Test
	void unknownArtifactIs404AndNothingElseRuns() {
		UUID id = UUID.randomUUID();
		when(queries.findDetail(id)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.detail(id)).isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No artifact with id " + id + ".");
		verify(queries, never()).versionsOf(any(), any(), any());
		verifyNoInteractions(mappingQueueService);
	}
}
