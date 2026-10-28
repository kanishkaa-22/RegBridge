package com.regbridge.core.requirement;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingQueueService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Browse and search requirements. Read-only; verbatim text is always passed through unchanged. */
@Service
@Transactional(readOnly = true)
public class RequirementService {

	static final int MAX_QUERY_LENGTH = 200;

	/** Plain list (JPQL): by regulation citation, then section. */
	static final SortOptions LIST_SORT = SortOptions.of("r.id",
			List.of(SortOptions.key("citation", "g.citation"),
					SortOptions.key("section", "r.section"),
					SortOptions.key("retrievalDate", "r.retrievalDate")),
			Sort.by("citation", "section"));

	/** Search (native SQL): by relevance, best first. */
	static final SortOptions SEARCH_SORT = SortOptions.of("r.id",
			List.of(SortOptions.key("rank", "rank"),
					SortOptions.key("citation", "g.citation"),
					SortOptions.key("section", "r.section"),
					SortOptions.key("retrievalDate", "r.retrieval_date")),
			Sort.by(Sort.Order.desc("rank")));

	private final RequirementQueries queries;
	private final MappingQueueService mappingQueueService;

	public RequirementService(RequirementQueries queries, MappingQueueService mappingQueueService) {
		this.queries = queries;
		this.mappingQueueService = mappingQueueService;
	}

	/**
	 * One page of requirements. With a non-blank q it's a keyword search ranked by relevance;
	 * otherwise a plain list. currentOnly = true hides superseded wording.
	 */
	public PageResponse<RequirementListItem> list(UUID regulationId, boolean currentOnly, String q,
			Pageable pageable) {
		String query = q == null ? null : q.strip();
		if (query == null || query.isEmpty()) {
			SortOptions.Resolved sort = LIST_SORT.resolve(pageable.getSort());
			return PageResponse.of(queries.list(regulationId, currentOnly, sort, pageable), sort.applied());
		}
		if (query.length() > MAX_QUERY_LENGTH) {
			throw new InvalidInputException("Parameter 'q' has %d characters; the maximum is %d."
					.formatted(query.length(), MAX_QUERY_LENGTH));
		}
		SortOptions.Resolved sort = SEARCH_SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.search(query, regulationId, currentOnly, sort, pageable), sort.applied());
	}

	/**
	 * Full text, regulation, version history and mappings (3 statements, whatever the data). Each version's word diff
	 * from the previous one is computed here, in memory (no extra statement).
	 */
	public RequirementDetail detail(UUID id) {
		RequirementDetailRow row = queries.findDetail(id)
				.orElseThrow(() -> new ResourceNotFoundException("requirement", id));
		return new RequirementDetail(row.id(), row.section(), row.verbatimText(), ContextPiece.parse(row.context()),
				row.source(), row.url(),
				row.retrievalDate(), row.current(), row.supersedesId(), row.synthetic(),
				new RequirementDetail.RegulationRef(row.regulationId(), row.regulationCitation(),
						row.regulationTitle(), row.regulationDocType(), row.regulatorCode(), row.regulationSynthetic()),
				withChanges(queries.history(id)),
				mappingQueueService.listForRequirement(id));
	}

	/** The chain, oldest first, each version with its word diff from the one before (the first has none). */
	static List<RequirementDetail.Version> withChanges(List<RequirementDetail.Version> chain) {
		List<RequirementDetail.Version> result = new ArrayList<>(chain.size());
		for (int i = 0; i < chain.size(); i++) {
			result.add(i == 0 ? chain.get(i) : chain.get(i).withChangesFrom(chain.get(i - 1)));
		}
		return result;
	}
}
