package com.regbridge.core.mapping;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A human reviewer approves or rejects a pending mapping.
 * Every rule is checked here first, so callers get a clear error; the database
 * (CHECK constraints incl. V3 maker-checker, V2 mapping_decision_final trigger) is the safety net.
 */
@Service
public class MappingDecisionService {

	static final int MAX_COMMENT_LENGTH = 2000;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final MappingRepository mappingRepository;
	private final ReviewerAccess reviewerAccess;
	private final TransactionSettings transactionSettings;
	private final Clock clock;

	public MappingDecisionService(MappingRepository mappingRepository, ReviewerAccess reviewerAccess,
			TransactionSettings transactionSettings, Clock clock) {
		this.mappingRepository = mappingRepository;
		this.reviewerAccess = reviewerAccess;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
	}

	/** The longest review time stored: anything longer (a tab left open) says nothing about the review. */
	static final int MAX_REVIEW_SECONDS = 3600;

	/** Approves a pending mapping. The comment is optional. */
	@Transactional
	public MappingQueueItem approve(UUID mappingId, UUID userId, String comment) {
		return approve(mappingId, userId, comment, null);
	}

	/** Approves a pending mapping, with the review time the browser measured (optional; implausible = unknown). */
	@Transactional
	public MappingQueueItem approve(UUID mappingId, UUID userId, String comment, Integer reviewSeconds) {
		return decide(mappingId, userId, MappingStatus.approved, normalize(comment), plausible(reviewSeconds));
	}

	/** Rejects a pending mapping. The comment (the reason) is required. */
	@Transactional
	public MappingQueueItem reject(UUID mappingId, UUID userId, String comment) {
		return reject(mappingId, userId, comment, null);
	}

	/** Rejects a pending mapping, with the review time the browser measured (optional; implausible = unknown). */
	@Transactional
	public MappingQueueItem reject(UUID mappingId, UUID userId, String comment, Integer reviewSeconds) {
		String reason = normalize(comment);
		if (reason == null) {
			throw new CommentRequiredException();
		}
		return decide(mappingId, userId, MappingStatus.rejected, reason, plausible(reviewSeconds));
	}

	/** A review time worth keeping: 1 second to 1 hour; anything else (missing, 0, negative, longer) is unknown. */
	static Integer plausible(Integer reviewSeconds) {
		return reviewSeconds != null && reviewSeconds >= 1 && reviewSeconds <= MAX_REVIEW_SECONDS ? reviewSeconds : null;
	}

	private MappingQueueItem decide(UUID mappingId, UUID userId, MappingStatus decision, String comment,
			Integer reviewSeconds) {
		AppUser reviewer = reviewerAccess.requireReviewer(userId);

		// Before any write: the audit trigger records this user, and a lock wait can't hang forever.
		transactionSettings.auditActor(reviewer.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// Row lock: a second decision on the same mapping waits here, then sees it is no longer pending.
		Mapping mapping = mappingRepository.findByIdForUpdate(mappingId)
				.orElseThrow(() -> new MappingNotFoundException(mappingId));
		if (mapping.getStatus() != MappingStatus.pending) {
			AppUser decidedBy = mapping.getReviewer();
			throw new MappingAlreadyDecidedException(mappingId, mapping.getStatus(),
					decidedBy == null ? null : decidedBy.getDisplayName(), mapping.getReviewedAt());
		}
		// Maker-checker: whoever created the mapping (person or AI service account) can't decide it.
		AppUser creator = mapping.getCreatedBy();
		if (creator != null && creator.getId().equals(reviewer.getId())) {
			throw new MakerCheckerException(mappingId, reviewer.getDisplayName());
		}
		if (reviewer.isSynthetic() && !mapping.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealMapping(reviewer);
		}

		// PostgreSQL stores microseconds; truncate so the returned value equals the stored one.
		mapping.decide(decision, reviewer, clock.instant().truncatedTo(ChronoUnit.MICROS), comment, reviewSeconds);

		// The JPQL query flushes the UPDATE first, so this reads the decided row back.
		return mappingRepository.findQueueRowById(mappingId)
				.map(MappingQueueService::toItem)
				.orElseThrow(() -> new MappingNotFoundException(mappingId));
	}

	/** Trims the comment; blank becomes null. Rejects comments over the limit. */
	static String normalize(String comment) {
		if (comment == null) {
			return null;
		}
		String trimmed = comment.strip();
		if (trimmed.isEmpty()) {
			return null;
		}
		if (trimmed.length() > MAX_COMMENT_LENGTH) {
			throw new CommentTooLongException(trimmed.length(), MAX_COMMENT_LENGTH);
		}
		return trimmed;
	}
}
