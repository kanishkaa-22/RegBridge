package com.regbridge.core.applicability;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.regbridge.core.artifact.Product;
import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.mapping.CommentRequiredException;
import com.regbridge.core.mapping.CommentTooLongException;
import com.regbridge.core.mapping.MappingCreateQueries;
import com.regbridge.core.mapping.NotCarriableException;
import com.regbridge.core.mapping.NothingToCarryForwardException;
import com.regbridge.core.mapping.SyntheticRealMixException;
import com.regbridge.core.requirement.Requirement;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applicability decisions: "requirement X (this version) does not apply to product Y", with maker-checker.
 * <ul>
 * <li>propose: a reviewer proposes not_applicable with a reason (pending)</li>
 * <li>confirm / reject: a different reviewer decides; decisions are final</li>
 * <li>withdraw: a reviewer proposes a withdrawal of a confirmed decision (a new pending record that
 * supersedes it once a different reviewer confirms it)</li>
 * <li>carry forward: after new wording, a reviewer proposes the decision again on the current wording
 * with a new reason (pending, linked to the old decision)</li>
 * </ul>
 * Every rule is checked here first, so callers get a clear error; the database (V5 CHECKs, the insert
 * trigger with its per-pair lock, the unique withdrawal index and the decision_final trigger) is the
 * safety net. The audit trigger records the acting user (set_config before every write).
 */
@Service
public class ApplicabilityService {

	static final int MAX_TEXT_LENGTH = 2000;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final ReviewerAccess reviewerAccess;
	private final ApplicabilityQueries queries;
	private final ApplicabilityRepository repository;
	private final MappingCreateQueries requirementLookups;
	private final TransactionSettings transactionSettings;
	private final Clock clock;

	public ApplicabilityService(ReviewerAccess reviewerAccess, ApplicabilityQueries queries,
			ApplicabilityRepository repository, MappingCreateQueries requirementLookups,
			TransactionSettings transactionSettings, Clock clock) {
		this.reviewerAccess = reviewerAccess;
		this.queries = queries;
		this.repository = repository;
		this.requirementLookups = requirementLookups;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
	}

	/** Proposes that a current requirement doesn't apply to a product. Pending until another reviewer decides. */
	@Transactional
	public ApplicabilityItem propose(UUID userId, ProposeApplicabilityRequest request) {
		// 1. Input (no database access yet)
		if (request == null || request.requirementId() == null) {
			throw new InvalidInputException("Field 'requirementId' is required.");
		}
		if (request.productId() == null) {
			throw new InvalidInputException("Field 'productId' is required.");
		}
		String reason = requiredText("reason", request.reason());

		// 2. Who
		AppUser proposer = reviewerAccess.requireReviewer(userId);

		// 3. The requirement must exist and be the current wording (a decision belongs to one version)
		Requirement requirement = requirementLookups.findRequirement(request.requirementId())
				.orElseThrow(() -> new ResourceNotFoundException("requirement", request.requirementId()));
		if (!requirement.isCurrent()) {
			throw superseded(requirement, false);
		}
		Product product = queries.findProduct(request.productId())
				.orElseThrow(() -> new ResourceNotFoundException("product", request.productId()));

		// 4. Synthetic and real data never mix
		if (requirement.isSynthetic() != product.isSynthetic()) {
			throw new SyntheticRealMixException(requirement.isSynthetic(), "product");
		}
		if (proposer.isSynthetic() && !requirement.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealApplicability(proposer);
		}

		// 5. Before any write: audit actor and a bounded lock wait
		transactionSettings.auditActor(proposer.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// 6. One active decision per pair. The per-pair lock (the same one the insert trigger takes)
		// makes this check and the insert atomic: a concurrent proposal waits, then sees this one.
		queries.lockPair(requirement.getId(), product.getId());
		queries.activeForPair(requirement.getId(), product.getId()).ifPresent(existing -> {
			throw new ApplicabilityDecisionExistsException(requirement.getSection(), product.getCode(),
					existing.getId(), existing.getStatus());
		});

		UUID id = queries.insert(requirement.getId(), product.getId(), ApplicabilityKind.not_applicable, null, reason,
				proposer.getId(), requirement.isSynthetic(), null);
		return get(id);
	}

	/** Confirms a pending record (not_applicable or withdrawal). The comment is optional. */
	@Transactional
	public ApplicabilityItem confirm(UUID decisionId, UUID userId, String comment) {
		return decide(decisionId, userId, ApplicabilityStatus.confirmed, optionalText(comment));
	}

	/** Rejects a pending record (not_applicable or withdrawal). The comment (the reason) is required. */
	@Transactional
	public ApplicabilityItem reject(UUID decisionId, UUID userId, String comment) {
		String reason = optionalText(comment);
		if (reason == null) {
			throw new CommentRequiredException();
		}
		return decide(decisionId, userId, ApplicabilityStatus.rejected, reason);
	}

	/**
	 * Proposes withdrawing a confirmed not_applicable decision: a new pending withdrawal record. The
	 * decision keeps counting until another reviewer confirms the withdrawal.
	 */
	@Transactional
	public ApplicabilityItem withdraw(UUID decisionId, UUID userId, WithdrawApplicabilityRequest request) {
		String reason = requiredText("reason", request == null ? null : request.reason());
		AppUser proposer = reviewerAccess.requireReviewer(userId);

		transactionSettings.auditActor(proposer.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// Row lock on the target: a second withdrawal of the same decision waits here, then sees the first.
		ApplicabilityDecision target = repository.findByIdForUpdate(decisionId)
				.orElseThrow(() -> new ApplicabilityNotFoundException(decisionId));
		if (target.getKind() != ApplicabilityKind.not_applicable || target.getStatus() != ApplicabilityStatus.confirmed) {
			throw new NotWithdrawableException(decisionId, target.getKind(), target.getStatus());
		}
		queries.openWithdrawalOf(decisionId).ifPresent(existing -> {
			throw new WithdrawalExistsException(decisionId, existing.getId(), existing.getStatus());
		});
		if (proposer.isSynthetic() && !target.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealApplicability(proposer);
		}

		UUID id = queries.insert(target.getRequirement().getId(), target.getProduct().getId(),
				ApplicabilityKind.withdrawal, target.getId(), reason, proposer.getId(), target.isSynthetic(), null);
		return get(id);
	}

	/**
	 * Carries a confirmed, not withdrawn not-applicable decision forward to the current wording of its
	 * requirement: a new pending decision linked to the old one. The reason is required and written anew
	 * (the old one was written for the old wording). Another reviewer must confirm it.
	 */
	@Transactional
	public ApplicabilityItem carryForward(UUID decisionId, UUID userId, CarryForwardApplicabilityRequest request) {
		String reason = requiredText("reason", request == null ? null : request.reason());
		AppUser proposer = reviewerAccess.requireReviewer(userId);

		transactionSettings.auditActor(proposer.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// Row lock on the source: a withdrawal of it can't be confirmed while we carry it forward.
		ApplicabilityDecision source = repository.findByIdForUpdate(decisionId)
				.orElseThrow(() -> new ApplicabilityNotFoundException(decisionId));
		if (source.getKind() != ApplicabilityKind.not_applicable || source.getStatus() != ApplicabilityStatus.confirmed) {
			throw new NotCarriableException("Applicability record", decisionId,
					source.getKind() == ApplicabilityKind.withdrawal ? "a withdrawal" : source.getStatus().name(),
					"a confirmed not-applicable decision");
		}
		if (queries.openWithdrawalOf(decisionId).filter(w -> w.getStatus() == ApplicabilityStatus.confirmed).isPresent()) {
			throw new NotCarriableException("Applicability decision", decisionId, "withdrawn",
					"a confirmed not-applicable decision that was not withdrawn");
		}
		if (proposer.isSynthetic() && !source.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealApplicability(proposer);
		}
		Requirement old = source.getRequirement();
		if (old.isCurrent()) {
			throw new NothingToCarryForwardException("Applicability decision", decisionId,
					"requirement %s (%s) is still the current wording.".formatted(old.getId(), old.getSection()));
		}
		UUID currentId = requirementLookups.currentVersionOf(old.getId())
				.orElseThrow(() -> new NothingToCarryForwardException("Applicability decision", decisionId,
						"requirement %s (%s) has no current wording.".formatted(old.getId(), old.getSection())));
		Requirement current = requirementLookups.findRequirement(currentId).orElseThrow();
		Product product = source.getProduct();

		// One active decision per pair, as for a proposal (same per-pair lock as the insert trigger)
		queries.lockPair(current.getId(), product.getId());
		queries.activeForPair(current.getId(), product.getId()).ifPresent(existing -> {
			throw new ApplicabilityDecisionExistsException(current.getSection(), product.getCode(),
					existing.getId(), existing.getStatus());
		});

		UUID id = queries.insert(current.getId(), product.getId(), ApplicabilityKind.not_applicable, null, reason,
				proposer.getId(), source.isSynthetic(), decisionId);
		return get(id);
	}

	private ApplicabilityItem decide(UUID decisionId, UUID userId, ApplicabilityStatus decision, String comment) {
		AppUser reviewer = reviewerAccess.requireReviewer(userId);

		transactionSettings.auditActor(reviewer.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);

		// Row lock: a second decision on the same record waits here, then sees it is no longer pending.
		ApplicabilityDecision record = repository.findByIdForUpdate(decisionId)
				.orElseThrow(() -> new ApplicabilityNotFoundException(decisionId));
		if (record.getStatus() != ApplicabilityStatus.pending) {
			AppUser decidedBy = record.getReviewer();
			throw new ApplicabilityAlreadyDecidedException(decisionId, record.getStatus(),
					decidedBy == null ? null : decidedBy.getDisplayName(), record.getReviewedAt());
		}
		// Maker-checker: whoever proposed the record can't decide it.
		if (record.getCreatedBy().getId().equals(reviewer.getId())) {
			throw new ApplicabilityMakerCheckerException(decisionId, record.getKind(), reviewer.getDisplayName());
		}
		if (reviewer.isSynthetic() && !record.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealApplicability(reviewer);
		}
		// A proposal for wording that has since been replaced can't take effect (rejecting it is fine).
		if (decision == ApplicabilityStatus.confirmed && record.getKind() == ApplicabilityKind.not_applicable
				&& !record.getRequirement().isCurrent()) {
			throw superseded(record.getRequirement(), true);
		}

		// PostgreSQL stores microseconds; truncate so the returned value equals the stored one.
		record.decide(decision, reviewer, clock.instant().truncatedTo(ChronoUnit.MICROS), comment);
		// The JPQL query flushes the UPDATE first, so this reads the decided row back.
		return get(decisionId);
	}

	private ApplicabilityItem get(UUID id) {
		return queries.byId(id).map(ApplicabilityItem::of).orElseThrow(() -> new ApplicabilityNotFoundException(id));
	}

	private ApplicabilityRequirementSupersededException superseded(Requirement requirement, boolean confirming) {
		return new ApplicabilityRequirementSupersededException(requirement.getId(), requirement.getSection(),
				requirementLookups.currentVersionOf(requirement.getId()).orElse(null), confirming);
	}

	/** Trims a required text field (reason); missing, blank or too long is a 400. */
	static String requiredText(String field, String value) {
		if (value == null || value.isBlank()) {
			throw new InvalidInputException("Field '%s' is required.".formatted(field));
		}
		String trimmed = value.strip();
		if (trimmed.length() > MAX_TEXT_LENGTH) {
			throw new InvalidInputException("Field '%s' has %d characters; the maximum is %d."
					.formatted(field, trimmed.length(), MAX_TEXT_LENGTH));
		}
		return trimmed;
	}

	/** Trims the review comment; blank becomes null. Rejects comments over the limit. */
	static String optionalText(String comment) {
		if (comment == null || comment.isBlank()) {
			return null;
		}
		String trimmed = comment.strip();
		if (trimmed.length() > MAX_TEXT_LENGTH) {
			throw new CommentTooLongException(trimmed.length(), MAX_TEXT_LENGTH);
		}
		return trimmed;
	}
}
