package com.regbridge.core.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.testsupport.WithAuthenticatedUser;
import com.regbridge.core.testsupport.WithWebSecurity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP layer: page JSON shape, paging parameters, detail JSON, Problem Details errors. */
@WebMvcTest(ProductController.class)
@WithWebSecurity
@WithAuthenticatedUser
class ProductControllerTest {

	private static final UUID ID = UUID.fromString("2a2b2c2d-2e2f-4031-8233-343536373839");

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ProductService service;

	@Test
	void listReturnsThePageShapeAndSizeIsCappedAt100() throws Exception {
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		when(service.list(pageable.capture())).thenReturn(new PageResponse<>(
				List.of(new ProductListItem(ID, "SYN-CVP", "Commercial Vehicle Package", "motor_commercial", "IN", true)),
				0, 100, 3, 1, false, List.of("code,asc", "id,asc")));

		mvc.perform(get("/api/products").param("size", "250"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].code").value("SYN-CVP"))
				.andExpect(jsonPath("$.items[0].lineOfBusiness").value("motor_commercial"))
				.andExpect(jsonPath("$.items[0].synthetic").value(true))
				.andExpect(jsonPath("$.totalItems").value(3));

		assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
	}

	@Test
	void detailShowsPolicyCountAndArtifactCountsPerType() throws Exception {
		Map<ArtifactType, Long> counts = new EnumMap<>(Map.of(ArtifactType.form, 9L, ArtifactType.rule, 10L,
				ArtifactType.rate, 7L, ArtifactType.guideline, 0L));
		when(service.detail(ID)).thenReturn(new ProductDetail(ID, "SYN-CVP", "Commercial Vehicle Package",
				"motor_commercial", "IN", 100, counts, true));

		mvc.perform(get("/api/products/" + ID))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.inForcePolicyCount").value(100))
				.andExpect(jsonPath("$.artifactCounts.form").value(9))
				.andExpect(jsonPath("$.artifactCounts.guideline").value(0))
				.andExpect(jsonPath("$.synthetic").value(true));
	}

	@Test
	void unknownProductIs404ProblemDetails() throws Exception {
		when(service.detail(ID)).thenThrow(new ResourceNotFoundException("product", ID));

		mvc.perform(get("/api/products/" + ID))
				.andExpect(status().isNotFound())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:regbridge:problem:product-not-found"))
				.andExpect(jsonPath("$.title").value("Product not found"));
	}

	@Test
	void idThatIsNotAUuidIs400() throws Exception {
		mvc.perform(get("/api/products/abc"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Path variable 'id' must be a UUID; got 'abc'."));
		verifyNoInteractions(service);
	}
}
