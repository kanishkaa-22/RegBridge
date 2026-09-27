package com.regbridge.core.mapping;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.AppUserRepository;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A human reviewer approves or rejects a pending mapping.
 * Every rule is checked here first, so callers get a clear error; the database
 * (CHECK constraints, V2 mapping_decision_final trigger) is the safety net.
 */
@Service
public class MappingDecisionService {

	static final int MAX_COMMENT_LENGTH = 2000;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final MappingRepository mappingRepository;
	private final AppUserRepository userRepository;
	private final TransactionSettings transactionSettings;
	private final Clock clock;

	public MappingDecisionService(MappingRepository mappingRepository, AppUserRepository userRepository,
			TransactionSettings transactionSettings, Clock clock) {
		this.mappingRepository = mappingRepository;
		this.userRepository = userRepository;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
	}

	/** Approves a pending mapping. The comment is optional. */
	@Transactional
	public MappingQueueItem approve(UUID mappingId, UUID userId, String comment) {
		return decide(mappingId, userId, MappingStatus.approved, normalize(comment));
	}

	/** Rejects a pending mapping. The comment (the reason) is required. */
	@Transactional
	public MappingQueueItem reject(UUID mappingId, UUID userId, String comment) {
		String reason = normalize(comment);
		if (reason == null) {
			throw new CommentRequiredException();
		}
		return decide(mappingId, userId, MappingStatus.rejected, reason);
	}

	private MappingQueueItem decide(UUID mappingId, UUID userId, MappingStatus decision, String comment) {
		AppUser reviewer = userRepository.findById(userId)
				.orElseThrow(() -> new UserNotFoundException(userId));
		if (!reviewer.isActive()) {
			throw NotAllowedToReviewException.inactive(reviewer);
		}
		if (reviewer.getRole() != UserRole.reviewer && reviewer.getRole() != UserRole.admin) {
			throw NotAllowedToReviewException.wrongRole(reviewer);
		}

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
		if (reviewer.isSynthetic() && !mapping.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealMapping(reviewer);
		}

		// PostgreSQL stores microseconds; truncate so the returned value equals the stored one.
		mapping.decide(decision, reviewer, clock.instant().truncatedTo(ChronoUnit.MICROS), comment);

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
