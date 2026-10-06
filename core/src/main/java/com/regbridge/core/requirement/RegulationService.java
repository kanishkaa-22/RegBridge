package com.regbridge.core.requirement;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.requirement.RegulationDetail.RegulatorSummary;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Browse regulations. Read-only. */
@Service
@Transactional(readOnly = true)
public class RegulationService {

	static final SortOptions SORT = SortOptions.of("g.id",
			List.of(SortOptions.key("citation", "g.citation"),
					SortOptions.key("title", "g.title"),
					SortOptions.nullableKey("publishedDate", "g.publishedDate"),
					SortOptions.nullableKey("effectiveDate", "g.effectiveDate")),
			Sort.by("citation"));

	private final RegulationQueries queries;

	public RegulationService(RegulationQueries queries) {
		this.queries = queries;
	}

	/** One page of regulations; filters are optional (blank = no filter). */
	public PageResponse<RegulationListItem> list(String regulatorCode, String docType, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(blankToNull(regulatorCode), blankToNull(docType), sort, pageable),
				sort.applied());
	}

	/** The regulation, its regulator and all its requirement summaries (2 statements). */
	public RegulationDetail detail(UUID id) {
		RegulationDetailRow row = queries.findDetail(id)
				.orElseThrow(() -> new ResourceNotFoundException("regulation", id));
		return new RegulationDetail(row.id(), row.citation(), row.title(), row.docType(), row.publishedDate(),
				row.effectiveDate(), row.repealedDate(), row.url(),
				new RegulatorSummary(row.regulatorCode(), row.regulatorName(), row.regulatorJurisdiction(),
						row.regulatorSynthetic()),
				queries.requirementsOf(id), row.synthetic());
	}

	static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}
}
