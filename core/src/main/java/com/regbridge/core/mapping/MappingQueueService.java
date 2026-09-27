package com.regbridge.core.mapping;

import java.util.List;

import com.regbridge.core.mapping.MappingQueueItem.ArtifactSummary;
import com.regbridge.core.mapping.MappingQueueItem.RequirementSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds the mapping review queue. Read-only: it never changes a mapping. */
@Service
@Transactional(readOnly = true)
public class MappingQueueService {

	private final MappingRepository mappingRepository;

	public MappingQueueService(MappingRepository mappingRepository) {
		this.mappingRepository = mappingRepository;
	}

	public List<MappingQueueItem> listByStatus(MappingStatus status) {
		return mappingRepository.findQueueByStatus(status).stream()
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
						row.regulationCitation(),
						row.section(),
						row.verbatimText(),
						row.requirementCurrent()),
				new ArtifactSummary(
						row.productCode(),
						row.artifactType(),
						row.artifactCode(),
						row.artifactVersion(),
						row.artifactTitle()));
	}
}
