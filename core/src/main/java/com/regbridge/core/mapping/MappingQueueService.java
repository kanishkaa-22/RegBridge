package com.regbridge.core.mapping;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingQueueItem.ArtifactSummary;
import com.regbridge.core.mapping.MappingQueueItem.RequirementSummary;
import com.regbridge.core.requirement.ContextPiece;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds the mapping review queue. Read-only: it never changes a mapping. */
@Service
@Transactional(readOnly = true)
public class MappingQueueService {

	/**
	 * Allowed sort keys. Default: oldest first, then highest confidence (then id, always).
	 * uncertainty = 0.5 - |confidence - 0.5| (0 = sure either way, 0.5 = a coin toss), so sort=uncertainty,desc puts
	 * the suggestions a decision teaches the AI most about first; rows without a confidence go last.
	 */
	static final SortOptions SORT = SortOptions.of("m.id",
			List.of(SortOptions.key("createdAt", "m.createdAt"),
					SortOptions.nullableKey("confidence", "m.confidence"),
					SortOptions.nullableKey("reviewedAt", "m.reviewedAt"),
					SortOptions.nullableKey("uncertainty", "(0.5 - abs(m.confidence - 0.5))")),
			Sort.by(Sort.Order.asc("createdAt"), Sort.Order.desc("confidence")));

	private final MappingQueries mappingQueries;

	public MappingQueueService(MappingQueries mappingQueries) {
		this.mappingQueries = mappingQueries;
	}

	static final int MAX_FLAG_FILTER_LENGTH = 200;

	/** One page of the review queue for a status. */
	public PageResponse<MappingQueueItem> listByStatus(MappingStatus status, Pageable pageable) {
		return listByStatus(status, null, pageable);
	}

	/**
	 * One page of the review queue for a status; with flag, only mappings having a flag that starts with it (e.g.
	 * flag=audit: the AI's random audit sample, which reviewers decide first). Blank or longer than 200 = 400.
	 */
	public PageResponse<MappingQueueItem> listByStatus(MappingStatus status, String flag, Pageable pageable) {
		String prefix = flag == null ? null : flag.strip();
		if (prefix != null && (prefix.isEmpty() || prefix.length() > MAX_FLAG_FILTER_LENGTH)) {
			throw new InvalidInputException("Parameter 'flag' must be 1 to %d characters (a flag prefix, e.g. audit)."
					.formatted(MAX_FLAG_FILTER_LENGTH));
		}
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		Page<MappingQueueItem> page = mappingQueries.queue(status, prefix, sort, pageable)
				.map(MappingQueueService::toItem);
		return PageResponse.of(page, sort.applied());
	}

	/** GET /api/mappings/{id}: one mapping in the queue shape (1 statement). */
	public MappingQueueItem get(UUID id) {
		return mappingQueries.byId(id).map(MappingQueueService::toItem)
				.orElseThrow(() -> new MappingNotFoundException(id));
	}

	/** All mappings pointing to one requirement (embedded in the requirement detail). */
	public List<MappingQueueItem> listForRequirement(UUID requirementId) {
		return mappingQueries.forRequirement(requirementId).stream()
				.map(MappingQueueService::toItem)
				.toList();
	}

	/** All mappings pointing to one artifact version (embedded in the artifact detail). */
	public List<MappingQueueItem> listForArtifact(UUID artifactId) {
		return mappingQueries.forArtifact(artifactId).stream()
				.map(MappingQueueService::toItem)
				.toList();
	}

	static MappingQueueItem toItem(MappingQueueRow row) {
		return new MappingQueueItem(
				row.id(),
				row.status(),
				row.origin(),
				row.confidence(),
				row.reviewerName(),
				row.reviewedAt(),
				row.comment(),
				new RequirementSummary(
						row.requirementId(),
						row.regulationCitation(),
						row.section(),
						row.verbatimText(),
						ContextPiece.parse(row.requirementContext()),
						row.requirementCurrent()),
				new ArtifactSummary(
						row.artifactId(),
						row.productCode(),
						row.artifactType(),
						row.artifactCode(),
						row.artifactVersion(),
						row.artifactTitle()),
				row.synthetic(),
				row.createdByName(),
				row.createdById(),
				row.note(),
				row.carriedForwardFrom(),
				row.rationale(),
				row.flags() == null ? List.of() : List.of(row.flags()),
				row.suggestionRunId() == null ? null
						: new MappingQueueItem.SuggestionRef(row.suggestionRunId(), row.modelName(), row.modelVersion()));
	}
}
