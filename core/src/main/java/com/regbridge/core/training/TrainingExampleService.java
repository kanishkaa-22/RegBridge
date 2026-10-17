package com.regbridge.core.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.user.ServiceAccess;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Training data for the AI service (service accounts only): decided mappings with their texts, and confirmed
 * not-applicable decisions. Read-only; a page costs the user lookup, one query and (when needed) a count.
 */
@Service
@Transactional(readOnly = true)
public class TrainingExampleService {

	static final String ACTION = "read training examples";

	static final SortOptions MAPPING_SORT = SortOptions.of("m.id",
			List.of(SortOptions.key("decidedAt", "m.reviewed_at")),
			Sort.by(Sort.Order.asc("decidedAt")));

	static final SortOptions NOT_APPLICABLE_SORT = SortOptions.of("d.id",
			List.of(SortOptions.key("decidedAt", "d.reviewed_at")),
			Sort.by(Sort.Order.asc("decidedAt")));

	private final TrainingExampleQueries queries;
	private final ServiceAccess serviceAccess;

	public TrainingExampleService(TrainingExampleQueries queries, ServiceAccess serviceAccess) {
		this.queries = queries;
		this.serviceAccess = serviceAccess;
	}

	/** @param status approved or rejected (null = both); pending is not a decision (400) */
	public PageResponse<TrainingExample> mappings(UUID userId, MappingStatus status, Instant decidedAfter,
			Pageable pageable) {
		if (status == MappingStatus.pending) {
			throw new InvalidInputException("Training examples are decided mappings; status must be approved or rejected.");
		}
		SortOptions.Resolved sort = MAPPING_SORT.resolve(pageable.getSort());
		serviceAccess.requireService(userId, ACTION);
		return PageResponse.of(queries.mappings(new TrainingExampleQueries.Filter(status, decidedAfter), sort, pageable),
				sort.applied());
	}

	public PageResponse<NotApplicableExample> notApplicable(UUID userId, Instant decidedAfter, Pageable pageable) {
		SortOptions.Resolved sort = NOT_APPLICABLE_SORT.resolve(pageable.getSort());
		serviceAccess.requireService(userId, ACTION);
		return PageResponse.of(queries.notApplicable(decidedAfter, sort, pageable), sort.applied());
	}
}
