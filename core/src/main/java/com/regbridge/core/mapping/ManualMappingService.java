package com.regbridge.core.mapping;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.requirement.Requirement;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A reviewer proposes a mapping by hand. It starts as pending; maker-checker means someone else
 * must approve or reject it. Every rule is checked here first (clear errors); the database
 * (UNIQUE pair, V3 CHECKs, synthetic-mixing trigger) is the safety net.
 */
@Service
public class ManualMappingService {

	static final int MAX_NOTE_LENGTH = 2000;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	/** "Today" for artifact validity is the Indian date, whatever the server's time zone. */
	static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	private final ReviewerAccess reviewerAccess;
	private final MappingCreateQueries queries;
	private final MappingRepository mappingRepository;
	private final TransactionSettings transactionSettings;
	private final Clock clock;

	public ManualMappingService(ReviewerAccess reviewerAccess, MappingCreateQueries queries,
			MappingRepository mappingRepository, TransactionSettings transactionSettings, Clock clock) {
		this.reviewerAccess = reviewerAccess;
		this.queries = queries;
		this.mappingRepository = mappingRepository;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
	}

	@Transactional
	public MappingQueueItem create(UUID userId, CreateMappingRequest request) {
		// 1. Input (no database access yet)
		if (request == null || request.requirementId() == null) {
			throw new InvalidInputException("Field 'requirementId' is required.");
		}
		if (request.artifactId() == null) {
			throw new InvalidInputException("Field 'artifactId' is required.");
		}
		String note = normalizeNote(request.note());

		// 2. Who: same rules as for decisions
		AppUser creator = reviewerAccess.requireReviewer(userId);

		// 3-4. The requirement must exist and be the current wording
		Requirement requirement = queries.findRequirement(request.requirementId())
				.orElseThrow(() -> new ResourceNotFoundException("requirement", request.requirementId()));
		if (!requirement.isCurrent()) {
			throw new RequirementSupersededException(requirement.getId(), requirement.getSection(),
					queries.currentVersionOf(requirement.getId()).orElse(null));
		}

		// 5-6. The artifact must exist and not be expired (in force today or starting later)
		Artifact artifact = queries.findArtifact(request.artifactId())
				.orElseThrow(() -> new ResourceNotFoundException("artifact", request.artifactId()));
		LocalDate today = LocalDate.ofInstant(clock.instant(), BUSINESS_ZONE);
		if (artifact.getExpirationDate() != null && !artifact.getExpirationDate().isAfter(today)) {
			Optional<Artifact> inForce = queries.versionInForce(artifact, today);
			throw new ArtifactExpiredException(artifact.getId(), artifact.getArtifactCode(), artifact.getVersion(),
					artifact.getExpirationDate(), today, inForce.map(Artifact::getId).orElse(null),
					inForce.map(Artifact::getVersion).orElse(null));
		}

		// 7-8. Synthetic and real data never mix
		if (requirement.isSynthetic() != artifact.isSynthetic()) {
			throw new SyntheticRealMixException(requirement.isSynthetic());
		}
		if (creator.isSynthetic() && !requirement.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserCreatingRealMapping(creator);
		}

		// 9. Before the write: the audit trigger records the creator; a lock wait can't hang forever
		transactionSettings.auditActor(creator.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// 10. Insert, unless the pair already has a mapping
		UUID id = queries.insertManual(requirement.getId(), artifact.getId(), creator.getId(), note,
				requirement.isSynthetic())
				.orElseThrow(() -> {
					Mapping existing = queries.findByPair(requirement.getId(), artifact.getId()).orElseThrow();
					return new MappingAlreadyExistsException(requirement.getSection(), artifact.getArtifactCode(),
							artifact.getVersion(), existing.getId(), existing.getStatus(), existing.getOrigin());
				});
		return mappingRepository.findQueueRowById(id)
				.map(MappingQueueService::toItem)
				.orElseThrow(() -> new MappingNotFoundException(id));
	}

	/** Trims the note; blank becomes null. Rejects notes over the limit. */
	static String normalizeNote(String note) {
		if (note == null || note.isBlank()) {
			return null;
		}
		String trimmed = note.strip();
		if (trimmed.length() > MAX_NOTE_LENGTH) {
			throw new InvalidInputException("Field 'note' has %d characters; the maximum is %d."
					.formatted(trimmed.length(), MAX_NOTE_LENGTH));
		}
		return trimmed;
	}
}
