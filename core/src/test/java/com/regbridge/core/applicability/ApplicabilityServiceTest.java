package com.regbridge.core.applicability;

import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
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
import com.regbridge.core.user.AppUserRepository;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import com.regbridge.core.user.UserNotFoundException;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

/** Service-layer unit tests, one per rule of proposing, deciding and withdrawing. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class ApplicabilityServiceTest {

	private static final Instant NOW = Instant.parse("2026-10-10T05:00:00.123456789Z");

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private ApplicabilityQueries queries;

	@Mock
	private ApplicabilityRepository repository;

	@Mock
	private MappingCreateQueries lookups;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser reviewerA = user("Synthetic Reviewer A", UserRole.reviewer, true, true);
	private final AppUser reviewerB = user("Synthetic Reviewer B", UserRole.reviewer, true, true);
	private final Requirement requirement = requirement(true, true);
	private final Product product = product(true);

	private ApplicabilityService service;

	@BeforeEach
	void setUp() {
		service = new ApplicabilityService(new ReviewerAccess(userRepository), queries, repository, lookups,
				transactionSettings, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	// ---------------- propose: input ----------------

	@Test
	void missingIdsOrReasonAre400AndNothingRuns() {
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'requirementId' is required.");
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), new ProposeApplicabilityRequest(null, product.getId(), "x")))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'requirementId' is required.");
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), new ProposeApplicabilityRequest(requirement.getId(), null, "x")))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'productId' is required.");
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request("   ")))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request(null)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		verifyNoInteractions(userRepository, queries, lookups, transactionSettings);
	}

	@Test
	void reasonOverTheLimitIs400AndIsTrimmed() {
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request("r".repeat(2001))))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' has 2001 characters; the maximum is 2000.");
		assertThat(ApplicabilityService.requiredText("reason", "  why  ")).isEqualTo("why");
		assertThat(ApplicabilityService.optionalText("   ")).isNull();
		assertThatThrownBy(() -> ApplicabilityService.optionalText("c".repeat(2001))).isInstanceOf(CommentTooLongException.class);
	}

	// ---------------- propose: who and what ----------------

	@Test
	void unknownInactiveAndViewerUsersAreRefusedBeforeAnyLookup() {
		UUID unknown = UUID.randomUUID();
		when(userRepository.findById(unknown)).thenReturn(Optional.empty());
		AppUser inactive = user("Synthetic Reviewer C (inactive)", UserRole.reviewer, false, true);
		AppUser viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		givenUser(inactive);
		givenUser(viewer);

		assertThatThrownBy(() -> service.propose(unknown, request("x"))).isInstanceOf(UserNotFoundException.class);
		assertThatThrownBy(() -> service.propose(inactive.getId(), request("x")))
				.isInstanceOf(NotAllowedToReviewException.class).hasMessage("User 'Synthetic Reviewer C (inactive)' is inactive and cannot review.");
		assertThatThrownBy(() -> service.propose(viewer.getId(), request("x")))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessage("User 'Synthetic Viewer' has role 'viewer'; only reviewer or admin can review.");
		verifyNoInteractions(queries, lookups, transactionSettings);
	}

	@Test
	void unknownRequirementOrProductIs404() {
		givenUser(reviewerA);
		when(lookups.findRequirement(requirement.getId())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request("x")))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No requirement with id " + requirement.getId() + ".");

		givenRequirement(requirement);
		when(queries.findProduct(product.getId())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request("x")))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No product with id " + product.getId() + ".");
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void oldWordingIs422NamingTheCurrentVersion() {
		Requirement old = requirement(false, true);
		UUID current = UUID.randomUUID();
		givenUser(reviewerA);
		givenRequirement(old);
		when(lookups.currentVersionOf(old.getId())).thenReturn(Optional.of(current));

		assertThatThrownBy(() -> service.propose(reviewerA.getId(),
				new ProposeApplicabilityRequest(old.getId(), product.getId(), "x")))
				.isInstanceOf(ApplicabilityRequirementSupersededException.class)
				.hasMessage("Requirement %s (Regulation 6(1)) is old wording. Decisions are made per requirement version. "
						.formatted(old.getId()) + "Assess the current version " + current + " instead.");
		verifyNoInteractions(transactionSettings);
		verify(queries, never()).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void syntheticAndRealNeverMix() {
		givenUser(reviewerA);
		givenRequirement(requirement);
		Product real = product(false);
		when(queries.findProduct(real.getId())).thenReturn(Optional.of(real));

		assertThatThrownBy(() -> service.propose(reviewerA.getId(),
				new ProposeApplicabilityRequest(requirement.getId(), real.getId(), "x")))
				.isInstanceOf(SyntheticRealMixException.class)
				.hasMessage("The requirement is synthetic test data but the product is real.");

		Requirement realRequirement = requirement(true, false);
		givenRequirement(realRequirement);
		assertThatThrownBy(() -> service.propose(reviewerA.getId(),
				new ProposeApplicabilityRequest(realRequirement.getId(), real.getId(), "x")))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("cannot propose, decide or withdraw a real applicability decision");
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void secondActiveDecisionForThePairIs409AfterTakingThePairLock() {
		givenProposable();
		ApplicabilityDecision existing = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB);
		when(queries.activeForPair(requirement.getId(), product.getId())).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> service.propose(reviewerA.getId(), request("x")))
				.isInstanceOf(ApplicabilityDecisionExistsException.class)
				.hasMessage("Requirement 'Regulation 6(1)' x product SYN-CVP already has a confirmed not-applicable "
						+ "decision (" + existing.getId() + "); withdraw it first to change it.");

		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(queries).lockPair(requirement.getId(), product.getId());
		order.verify(queries).activeForPair(requirement.getId(), product.getId());
		verify(queries, never()).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void proposalInsertsAPendingNotApplicableWithTheTrimmedReasonAsTheProposer() {
		givenProposable();
		UUID id = UUID.randomUUID();
		when(queries.activeForPair(requirement.getId(), product.getId())).thenReturn(Optional.empty());
		when(queries.insert(requirement.getId(), product.getId(), ApplicabilityKind.not_applicable, null,
				"Fleet product: no free-look period.", reviewerA.getId(), true, null)).thenReturn(id);
		when(queries.byId(id)).thenReturn(Optional.of(row(id, ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, null)));

		ApplicabilityItem item = service.propose(reviewerA.getId(), request("  Fleet product: no free-look period.  "));

		assertThat(item.id()).isEqualTo(id);
		assertThat(item.active()).isTrue();
		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(transactionSettings).lockTimeout(ApplicabilityService.LOCK_TIMEOUT);
		order.verify(queries).lockPair(requirement.getId(), product.getId());
		order.verify(queries).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	// ---------------- confirm / reject ----------------

	@Test
	void proposerCannotDecideTheirOwnProposal() {
		givenUser(reviewerA);
		ApplicabilityDecision mine = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerA);
		when(repository.findByIdForUpdate(mine.getId())).thenReturn(Optional.of(mine));

		assertThatThrownBy(() -> service.confirm(mine.getId(), reviewerA.getId(), null))
				.isInstanceOf(ApplicabilityMakerCheckerException.class)
				.hasMessage("Synthetic Reviewer A proposed applicability decision " + mine.getId()
						+ "; another reviewer must confirm or reject it.");
		assertThat(mine.getStatus()).isEqualTo(ApplicabilityStatus.pending);

		ApplicabilityDecision myWithdrawal = decision(ApplicabilityKind.withdrawal, ApplicabilityStatus.pending, reviewerA);
		when(repository.findByIdForUpdate(myWithdrawal.getId())).thenReturn(Optional.of(myWithdrawal));
		assertThatThrownBy(() -> service.reject(myWithdrawal.getId(), reviewerA.getId(), "no"))
				.isInstanceOf(ApplicabilityMakerCheckerException.class).hasMessageContaining("proposed withdrawal ");
	}

	@Test
	void decidedRecordIs409NamingTheReviewer() {
		givenUser(reviewerA);
		ApplicabilityDecision decided = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB);
		Instant at = Instant.parse("2026-09-22T05:30:00Z");
		ReflectionTestUtils.setField(decided, "reviewer", reviewerB);
		ReflectionTestUtils.setField(decided, "reviewedAt", at);
		when(repository.findByIdForUpdate(decided.getId())).thenReturn(Optional.of(decided));

		assertThatThrownBy(() -> service.reject(decided.getId(), reviewerA.getId(), "no"))
				.isInstanceOf(ApplicabilityAlreadyDecidedException.class)
				.hasMessage("Applicability decision " + decided.getId() + " was already confirmed by Synthetic Reviewer B at "
						+ at + "; only pending decisions can be confirmed or rejected.");
	}

	@Test
	void rejectionNeedsACommentAndNothingRunsWithoutOne() {
		assertThatThrownBy(() -> service.reject(UUID.randomUUID(), reviewerA.getId(), "  "))
				.isInstanceOf(CommentRequiredException.class);
		verifyNoInteractions(userRepository, repository, transactionSettings);
	}

	@Test
	void proposalForWordingReplacedSinceCannotBeConfirmedButCanBeRejected() {
		givenUser(reviewerB);
		ApplicabilityDecision stale = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerA);
		Requirement old = requirement(false, true);
		ReflectionTestUtils.setField(stale, "requirement", old);
		UUID current = UUID.randomUUID();
		when(repository.findByIdForUpdate(stale.getId())).thenReturn(Optional.of(stale));
		when(lookups.currentVersionOf(old.getId())).thenReturn(Optional.of(current));

		assertThatThrownBy(() -> service.confirm(stale.getId(), reviewerB.getId(), null))
				.isInstanceOf(ApplicabilityRequirementSupersededException.class)
				.hasMessageContaining("This proposal can't be confirmed; reject it. Assess the current version " + current);
		assertThat(stale.getStatus()).isEqualTo(ApplicabilityStatus.pending);

		when(queries.byId(stale.getId())).thenReturn(Optional.of(
				row(stale.getId(), ApplicabilityKind.not_applicable, ApplicabilityStatus.rejected, null)));
		service.reject(stale.getId(), reviewerB.getId(), "Wording changed; reassess.");
		assertThat(stale.getStatus()).isEqualTo(ApplicabilityStatus.rejected);
	}

	@Test
	void confirmationRecordsReviewerTimeAndTrimmedCommentAsTheAuditActor() {
		givenUser(reviewerB);
		ApplicabilityDecision pending = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerA);
		when(repository.findByIdForUpdate(pending.getId())).thenReturn(Optional.of(pending));
		when(queries.byId(pending.getId())).thenReturn(Optional.of(
				row(pending.getId(), ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, null)));

		service.confirm(pending.getId(), reviewerB.getId(), "  Agreed.  ");

		assertThat(pending.getStatus()).isEqualTo(ApplicabilityStatus.confirmed);
		assertThat(pending.getReviewer()).isSameAs(reviewerB);
		assertThat(pending.getReviewedAt()).isEqualTo(Instant.parse("2026-10-10T05:00:00.123456Z"));   // microseconds
		assertThat(pending.getReviewComment()).isEqualTo("Agreed.");
		InOrder order = inOrder(transactionSettings, repository);
		order.verify(transactionSettings).auditActor(reviewerB.getId());
		order.verify(repository).findByIdForUpdate(pending.getId());
	}

	@Test
	void syntheticReviewerCannotDecideARealRecord() {
		givenUser(reviewerB);
		ApplicabilityDecision real = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerA);
		ReflectionTestUtils.setField(real, "synthetic", false);
		when(repository.findByIdForUpdate(real.getId())).thenReturn(Optional.of(real));

		assertThatThrownBy(() -> service.confirm(real.getId(), reviewerB.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class);
	}

	@Test
	void unknownRecordIs404() {
		givenUser(reviewerB);
		UUID unknown = UUID.randomUUID();
		when(repository.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.confirm(unknown, reviewerB.getId(), null))
				.isInstanceOf(ApplicabilityNotFoundException.class)
				.hasMessage("No applicability decision with id " + unknown + ".");
		assertThatThrownBy(() -> service.withdraw(unknown, reviewerB.getId(), new WithdrawApplicabilityRequest("x")))
				.isInstanceOf(ApplicabilityNotFoundException.class);
	}

	// ---------------- withdraw ----------------

	@Test
	void onlyAConfirmedNotApplicableCanBeWithdrawn() {
		givenUser(reviewerA);
		ApplicabilityDecision pending = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerB);
		ApplicabilityDecision rejected = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.rejected, reviewerB);
		ApplicabilityDecision withdrawal = decision(ApplicabilityKind.withdrawal, ApplicabilityStatus.confirmed, reviewerB);
		for (ApplicabilityDecision d : new ApplicabilityDecision[] {pending, rejected, withdrawal}) {
			when(repository.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));
		}

		assertThatThrownBy(() -> service.withdraw(pending.getId(), reviewerA.getId(), new WithdrawApplicabilityRequest("x")))
				.isInstanceOf(NotWithdrawableException.class).hasMessageContaining("still pending; reject it instead");
		assertThatThrownBy(() -> service.withdraw(rejected.getId(), reviewerA.getId(), new WithdrawApplicabilityRequest("x")))
				.isInstanceOf(NotWithdrawableException.class).hasMessageContaining("never took effect");
		assertThatThrownBy(() -> service.withdraw(withdrawal.getId(), reviewerA.getId(), new WithdrawApplicabilityRequest("x")))
				.isInstanceOf(NotWithdrawableException.class).hasMessageContaining("is itself a withdrawal");
		verify(queries, never()).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void secondWithdrawalIs409NamingTheFirst() {
		givenUser(reviewerA);
		ApplicabilityDecision confirmed = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB);
		ApplicabilityDecision open = decision(ApplicabilityKind.withdrawal, ApplicabilityStatus.pending, reviewerB);
		when(repository.findByIdForUpdate(confirmed.getId())).thenReturn(Optional.of(confirmed));
		when(queries.openWithdrawalOf(confirmed.getId())).thenReturn(Optional.of(open));

		assertThatThrownBy(() -> service.withdraw(confirmed.getId(), reviewerA.getId(), new WithdrawApplicabilityRequest("x")))
				.isInstanceOf(WithdrawalExistsException.class)
				.hasMessage("Applicability decision " + confirmed.getId() + " already has a pending withdrawal ("
						+ open.getId() + "); confirm or reject it first.");
	}

	@Test
	void withdrawalNeedsAReasonAndInsertsAPendingWithdrawalOfTheSamePair() {
		assertThatThrownBy(() -> service.withdraw(UUID.randomUUID(), reviewerA.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		verifyNoInteractions(userRepository);

		givenUser(reviewerA);
		ApplicabilityDecision confirmed = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB);
		UUID id = UUID.randomUUID();
		when(repository.findByIdForUpdate(confirmed.getId())).thenReturn(Optional.of(confirmed));
		when(queries.openWithdrawalOf(confirmed.getId())).thenReturn(Optional.empty());
		when(queries.insert(requirement.getId(), product.getId(), ApplicabilityKind.withdrawal, confirmed.getId(),
				"Product now sold to individuals.", reviewerA.getId(), true, null)).thenReturn(id);
		when(queries.byId(id)).thenReturn(Optional.of(
				row(id, ApplicabilityKind.withdrawal, ApplicabilityStatus.pending, confirmed.getId())));

		ApplicabilityItem item = service.withdraw(confirmed.getId(), reviewerA.getId(),
				new WithdrawApplicabilityRequest(" Product now sold to individuals. "));

		assertThat(item.kind()).isEqualTo(ApplicabilityKind.withdrawal);
		assertThat(item.supersedesId()).isEqualTo(confirmed.getId());
		assertThat(item.active()).isFalse();
		verify(transactionSettings).auditActor(reviewerA.getId());
	}

	// ---------------- carry forward to new wording ----------------

	@Test
	void carryForwardNeedsANewReasonAndNothingRunsWithoutOne() {
		UUID id = UUID.randomUUID();
		assertThatThrownBy(() -> service.carryForward(id, reviewerA.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		assertThatThrownBy(() -> service.carryForward(id, reviewerA.getId(), new CarryForwardApplicabilityRequest("  ")))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'reason' is required.");
		verifyNoInteractions(userRepository, repository, queries, transactionSettings);
	}

	@Test
	void onlyAConfirmedNotWithdrawnDecisionCanBeCarriedForward() {
		givenUser(reviewerA);
		ApplicabilityDecision pending = onOldWording(decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerB));
		ApplicabilityDecision withdrawal = onOldWording(decision(ApplicabilityKind.withdrawal, ApplicabilityStatus.confirmed, reviewerB));
		ApplicabilityDecision withdrawn = onOldWording(decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB));
		for (ApplicabilityDecision d : new ApplicabilityDecision[] {pending, withdrawal, withdrawn}) {
			when(repository.findByIdForUpdate(d.getId())).thenReturn(Optional.of(d));
		}
		when(queries.openWithdrawalOf(withdrawn.getId())).thenReturn(Optional.of(
				decision(ApplicabilityKind.withdrawal, ApplicabilityStatus.confirmed, reviewerA)));

		assertThatThrownBy(() -> service.carryForward(pending.getId(), reviewerA.getId(), reason()))
				.isInstanceOf(NotCarriableException.class).hasMessage("Applicability record " + pending.getId()
						+ " is pending; only a confirmed not-applicable decision can be carried forward.");
		assertThatThrownBy(() -> service.carryForward(withdrawal.getId(), reviewerA.getId(), reason()))
				.isInstanceOf(NotCarriableException.class).hasMessageContaining("is a withdrawal");
		assertThatThrownBy(() -> service.carryForward(withdrawn.getId(), reviewerA.getId(), reason()))
				.isInstanceOf(NotCarriableException.class).hasMessageContaining("is withdrawn");
		verify(queries, never()).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void decisionOnTheCurrentWordingHasNothingToCarryForwardTo() {
		givenUser(reviewerA);
		ApplicabilityDecision current = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB);
		when(repository.findByIdForUpdate(current.getId())).thenReturn(Optional.of(current));

		assertThatThrownBy(() -> service.carryForward(current.getId(), reviewerA.getId(), reason()))
				.isInstanceOf(NothingToCarryForwardException.class)
				.hasMessageContaining("is still the current wording");
	}

	@Test
	void activeDecisionOnTheNewWordingIs409() {
		givenUser(reviewerA);
		ApplicabilityDecision old = onOldWording(decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB));
		givenCarriable(old);
		ApplicabilityDecision existing = decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, reviewerB);
		when(queries.activeForPair(requirement.getId(), product.getId())).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> service.carryForward(old.getId(), reviewerA.getId(), reason()))
				.isInstanceOf(ApplicabilityDecisionExistsException.class).hasMessageContaining(existing.getId().toString());
		verify(queries, never()).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void carryForwardInsertsAPendingDecisionOnTheCurrentWordingWithTheNewReasonAndTheLink() {
		givenUser(reviewerA);
		ApplicabilityDecision old = onOldWording(decision(ApplicabilityKind.not_applicable, ApplicabilityStatus.confirmed, reviewerB));
		givenCarriable(old);
		UUID id = UUID.randomUUID();
		when(queries.activeForPair(requirement.getId(), product.getId())).thenReturn(Optional.empty());
		when(queries.insert(requirement.getId(), product.getId(), ApplicabilityKind.not_applicable, null,
				"Still a motor policy.", reviewerA.getId(), true, old.getId())).thenReturn(id);
		when(queries.byId(id)).thenReturn(Optional.of(row(id, ApplicabilityKind.not_applicable, ApplicabilityStatus.pending, null)));

		service.carryForward(old.getId(), reviewerA.getId(), new CarryForwardApplicabilityRequest("  Still a motor policy. "));

		InOrder order = inOrder(transactionSettings, repository, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(repository).findByIdForUpdate(old.getId());
		order.verify(queries).lockPair(requirement.getId(), product.getId());
		order.verify(queries).insert(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
	}

	private static CarryForwardApplicabilityRequest reason() {
		return new CarryForwardApplicabilityRequest("New reason.");
	}

	/** Puts the decision on superseded wording whose current version is this test's requirement. */
	private ApplicabilityDecision onOldWording(ApplicabilityDecision d) {
		ReflectionTestUtils.setField(d, "requirement", requirement(false, true));
		return d;
	}

	private void givenCarriable(ApplicabilityDecision old) {
		when(repository.findByIdForUpdate(old.getId())).thenReturn(Optional.of(old));
		when(queries.openWithdrawalOf(old.getId())).thenReturn(Optional.empty());
		when(lookups.currentVersionOf(old.getRequirement().getId())).thenReturn(Optional.of(requirement.getId()));
		when(lookups.findRequirement(requirement.getId())).thenReturn(Optional.of(requirement));
	}

	// ---------------- helpers ----------------

	private ProposeApplicabilityRequest request(String reason) {
		return new ProposeApplicabilityRequest(requirement.getId(), product.getId(), reason);
	}

	private void givenProposable() {
		givenUser(reviewerA);
		givenRequirement(requirement);
		when(queries.findProduct(product.getId())).thenReturn(Optional.of(product));
	}

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	private void givenRequirement(Requirement r) {
		when(lookups.findRequirement(r.getId())).thenReturn(Optional.of(r));
	}

	private ApplicabilityDecision decision(ApplicabilityKind kind, ApplicabilityStatus status, AppUser createdBy) {
		ApplicabilityDecision d = instantiate(ApplicabilityDecision.class);
		ReflectionTestUtils.setField(d, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(d, "requirement", requirement);
		ReflectionTestUtils.setField(d, "product", product);
		ReflectionTestUtils.setField(d, "kind", kind);
		ReflectionTestUtils.setField(d, "status", status);
		ReflectionTestUtils.setField(d, "reason", "Test reason.");
		ReflectionTestUtils.setField(d, "createdBy", createdBy);
		ReflectionTestUtils.setField(d, "synthetic", true);
		return d;
	}

	private ApplicabilityRow row(UUID id, ApplicabilityKind kind, ApplicabilityStatus status, UUID supersedesId) {
		return new ApplicabilityRow(id, kind, status, requirement.getId(), "SYN-IRA/REG/2025/03", "Regulation 6(1)", true,
				product.getId(), "SYN-CVP", "Test reason.", reviewerA.getId(), reviewerA.getDisplayName(), NOW,
				null, null, null, null, supersedesId, null, null, true, null);
	}

	private static Requirement requirement(boolean current, boolean synthetic) {
		Requirement r = instantiate(Requirement.class);
		ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "section", "Regulation 6(1)");
		ReflectionTestUtils.setField(r, "current", current);
		ReflectionTestUtils.setField(r, "synthetic", synthetic);
		return r;
	}

	private static Product product(boolean synthetic) {
		Product p = instantiate(Product.class);
		ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(p, "code", "SYN-CVP");
		ReflectionTestUtils.setField(p, "synthetic", synthetic);
		return p;
	}

	private static <T> T instantiate(Class<T> type) {
		try {
			return ReflectionUtils.accessibleConstructor(type).newInstance();
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
