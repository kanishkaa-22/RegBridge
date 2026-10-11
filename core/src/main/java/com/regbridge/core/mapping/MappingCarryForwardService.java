package com.regbridge.core.mapping;

import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.requirement.Requirement;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Carry forward: a reviewer proposes an approved mapping again on the newest wording of its requirement
 * and the newest non-expired version of its artifact (future versions included), in one step. The new
 * mapping is pending, has origin carried_forward and links to its source; maker-checker applies as for
 * every mapping. Nothing is approved automatically. The V6 CHECKs and trigger are the safety net.
 */
@Service
public class MappingCarryForwardService {

	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final ReviewerAccess reviewerAccess;
	private final MappingCreateQueries queries;
	private final MappingRepository mappingRepository;
	private final TransactionSettings transactionSettings;
	private final BusinessDate businessDate;

	public MappingCarryForwardService(ReviewerAccess reviewerAccess, MappingCreateQueries queries,
			MappingRepository mappingRepository, TransactionSettings transactionSettings, BusinessDate businessDate) {
		this.reviewerAccess = reviewerAccess;
		this.queries = queries;
		this.mappingRepository = mappingRepository;
		this.transactionSettings = transactionSettings;
		this.businessDate = businessDate;
	}

	@Transactional
	public MappingQueueItem carryForward(UUID sourceId, UUID userId, CarryForwardRequest request) {
		// 1. Input and who
		String note = ManualMappingService.normalizeNote(request == null ? null : request.note());
		AppUser creator = reviewerAccess.requireReviewer(userId);

		// 2. The source must be an approved mapping
		Mapping source = queries.findMapping(sourceId).orElseThrow(() -> new MappingNotFoundException(sourceId));
		if (source.getStatus() != MappingStatus.approved) {
			throw new NotCarriableException("Mapping", sourceId, source.getStatus().name(), "an approved mapping");
		}
		if (creator.isSynthetic() && !source.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserCreatingRealMapping(creator);
		}

		// 3. Targets: the newest wording, and the newest version that hasn't expired (Indian date)
		Requirement oldRequirement = source.getRequirement();
		UUID targetRequirementId = queries.currentVersionOf(oldRequirement.getId())
				.orElseThrow(() -> new NothingToCarryForwardException("Mapping", sourceId,
						"requirement %s (%s) has no current wording.".formatted(oldRequirement.getId(),
								oldRequirement.getSection())));
		Requirement targetRequirement = queries.findRequirement(targetRequirementId).orElseThrow();
		Artifact oldArtifact = source.getArtifact();
		LocalDate today = businessDate.today();
		Artifact targetArtifact = queries.newestNotExpired(oldArtifact, today)
				.filter(newest -> newest.getVersion() >= oldArtifact.getVersion())
				.orElseThrow(() -> new ArtifactExpiredException(oldArtifact.getId(), oldArtifact.getArtifactCode(),
						oldArtifact.getVersion(), oldArtifact.getExpirationDate(), today, null, null));
		if (targetRequirement.getId().equals(oldRequirement.getId())
				&& targetArtifact.getId().equals(oldArtifact.getId())) {
			throw new NothingToCarryForwardException("Mapping", sourceId,
					"it already uses the current wording of %s and the newest version of %s (v%d)."
							.formatted(oldRequirement.getSection(), oldArtifact.getArtifactCode(), oldArtifact.getVersion()));
		}

		// 4. Before the write: the audit trigger records the creator; a lock wait can't hang forever
		transactionSettings.auditActor(creator.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// 5. Insert, unless the target pair already has a mapping (e.g. a pending AI suggestion): decide that one
		UUID id = queries.insertCarriedForward(targetRequirement.getId(), targetArtifact.getId(), creator.getId(), note,
				sourceId, source.isSynthetic())
				.orElseThrow(() -> {
					Mapping existing = queries.findByPair(targetRequirement.getId(), targetArtifact.getId()).orElseThrow();
					return new MappingAlreadyExistsException(targetRequirement.getSection(),
							targetArtifact.getArtifactCode(), targetArtifact.getVersion(), existing.getId(),
							existing.getStatus(), existing.getOrigin());
				});
		return mappingRepository.findQueueRowById(id)
				.map(MappingQueueService::toItem)
				.orElseThrow(() -> new MappingNotFoundException(id));
	}
}
