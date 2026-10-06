package com.regbridge.core.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Service-layer unit test: no Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

	@Mock
	private ProductQueries queries;

	@InjectMocks
	private ProductService service;

	@Test
	void listIsSortedByCodeByDefault() {
		when(queries.list(any(), any())).thenReturn(new PageImpl<>(List.of()));

		PageResponse<ProductListItem> page = service.list(PageRequest.of(0, 20));

		assertThat(page.sort()).containsExactly("code,asc", "id,asc");
	}

	@Test
	void unknownSortKeyIs400() {
		assertThatThrownBy(() -> service.list(PageRequest.of(0, 20, Sort.by("jurisdiction"))))
				.isInstanceOf(InvalidInputException.class)
				.hasMessage("Sort 'jurisdiction' is not allowed; use one of: code, name.");
	}

	@Test
	void detailCombinesTheRowAndTheArtifactCounts() {
		UUID id = UUID.randomUUID();
		Map<ArtifactType, Long> counts = new EnumMap<>(Map.of(ArtifactType.form, 9L, ArtifactType.rule, 10L,
				ArtifactType.rate, 7L, ArtifactType.guideline, 0L));
		when(queries.findDetail(id)).thenReturn(Optional.of(
				new ProductDetailRow(id, "SYN-CVP", "Commercial Vehicle Package", "motor_commercial", "IN", true, 100)));
		when(queries.artifactCounts(id)).thenReturn(counts);

		ProductDetail detail = service.detail(id);

		assertThat(detail.code()).isEqualTo("SYN-CVP");
		assertThat(detail.lineOfBusiness()).isEqualTo("motor_commercial");
		assertThat(detail.inForcePolicyCount()).isEqualTo(100);
		assertThat(detail.artifactCounts()).isSameAs(counts);
		assertThat(detail.synthetic()).isTrue();
	}

	@Test
	void unknownProductIs404AndCountsAreNotQueried() {
		UUID id = UUID.randomUUID();
		when(queries.findDetail(id)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.detail(id)).isInstanceOf(ResourceNotFoundException.class)
				.hasMessage("No product with id " + id + ".");
		verify(queries).findDetail(id);
		verifyNoMoreInteractions(queries);
	}
}
