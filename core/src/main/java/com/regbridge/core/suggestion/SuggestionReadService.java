package com.regbridge.core.suggestion;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.suggestion.SuggestionRunResult.SuggestionRunSummary;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only: list of runs (1 statement + count), one run with its mappings (2). */
@Service
@Transactional(readOnly = true)
public class SuggestionReadService {

	static final SortOptions SORT = SortOptions.of("s.id",
			List.of(SortOptions.key("createdAt", "s.created_at"),
					SortOptions.key("model", "s.model_name"),
					SortOptions.key("modelVersion", "s.model_version")),
			Sort.by(Sort.Order.desc("createdAt")));

	private final SuggestionQueries queries;

	public SuggestionReadService(SuggestionQueries queries) {
		this.queries = queries;
	}

	public PageResponse<SuggestionRunSummary> list(String model, String modelVersion, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(new SuggestionQueries.Filter(model, modelVersion), sort, pageable),
				sort.applied());
	}

	public SuggestionRunDetail get(UUID id) {
		SuggestionRunSummary run = queries.summary(id).orElseThrow(() -> new ResourceNotFoundException("suggestion-run", id));
		return new SuggestionRunDetail(run, queries.mappingsOfRun(id));
	}
}
