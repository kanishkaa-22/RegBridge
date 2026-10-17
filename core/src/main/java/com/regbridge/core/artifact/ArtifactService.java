package com.regbridge.core.artifact;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingQueueService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Browse artifacts. Read-only. */
@Service
@Transactional(readOnly = true)
public class ArtifactService {

	/** Default: product, type (enum order: form, rule, rate, guideline), code, version. */
	static final SortOptions SORT = SortOptions.of("a.id",
			List.of(SortOptions.key("productCode", "p.code"),
					SortOptions.key("type", "a.type"),
					SortOptions.key("code", "a.artifactCode"),
					SortOptions.key("version", "a.version"),
					SortOptions.key("effectiveDate", "a.effectiveDate"),
					SortOptions.key("title", "a.title")),
			Sort.by("productCode", "type", "code", "version"));

	private final ArtifactQueries queries;
	private final MappingQueueService mappingQueueService;

	public ArtifactService(ArtifactQueries queries, MappingQueueService mappingQueueService) {
		this.queries = queries;
		this.mappingQueueService = mappingQueueService;
	}

	/** One page of artifacts; all filters are optional. */
	public PageResponse<ArtifactListItem> list(UUID productId, ArtifactType type, LocalDate inForceOn,
			Pageable pageable) {
		return list(productId, type, inForceOn, false, pageable);
	}

	/** includeBody: each row also carries body and attributes (for the AI service), still 1 or 2 statements. */
	public PageResponse<ArtifactListItem> list(UUID productId, ArtifactType type, LocalDate inForceOn,
			boolean includeBody, Pageable pageable) {
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		return PageResponse.of(queries.list(productId, type, inForceOn, includeBody, sort, pageable), sort.applied());
	}

	/** Artifact with body and attributes, all versions of its code, and its mappings (3 statements). */
	public ArtifactDetail detail(UUID id) {
		ArtifactDetailRow row = queries.findDetail(id)
				.orElseThrow(() -> new ResourceNotFoundException("artifact", id));
		return new ArtifactDetail(row.id(), row.productId(), row.productCode(), row.productName(), row.type(),
				row.code(), row.version(), row.title(), row.body(), row.attributes(), row.storagePath(),
				row.effectiveDate(), row.expirationDate(), row.synthetic(),
				queries.versionsOf(row.productId(), row.type(), row.code()),
				mappingQueueService.listForArtifact(id));
	}
}
