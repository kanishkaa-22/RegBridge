package com.regbridge.core.mapping;

import static com.regbridge.core.TestEntities.decidedMapping;
import static com.regbridge.core.TestEntities.pendingMapping;
import static com.regbridge.core.TestEntities.pendingMappingCreatedBy;
import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.db.TransactionSettings;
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
import org.springframework.http.ProblemDetail;

/** Service-layer unit tests, one per review rule. No Spring context, no database. */
@ExtendWith(MockitoExtension.class)
class MappingDecisionServiceTest {

	static final UUID REQUIREMENT_ID = UUID.fromString("e1e00000-0000-4000-8000-000000000001");
	static final UUID ARTIFACT_ID = UUID.fromString("e2e00000-0000-4000-8000-000000000002");


	/** Nanosecond precision on purpose: the service must truncate to microseconds like PostgreSQL. */
	private static final Instant NOW = Instant.parse("2026-09-27T10:15:02.123456789Z");
	private static final Instant NOW_IN_DB = Instant.parse("2026-09-27T10:15:02.123456Z");

	@Mock
	private MappingRepository mappingRepository;

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private TransactionSettings transactionSettings;

	private MappingDecisionService service;

	private final AppUser reviewer = user("Synthetic Reviewer A", UserRole.reviewer, true, true);

	@BeforeEach
	void setUp() {
		service = new MappingDecisionService(mappingRepository, new ReviewerAccess(userRepository), transactionSettings,
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	// ---------------- approve ----------------

	@Test
	void approveRecordsDecisionReviewerTimeAndTrimmedComment() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		MappingQueueItem item = service.approve(mapping.getId(), reviewer.getId(), "  CIS covers all listed items.  ");

		assertThat(mapping.getStatus()).isEqualTo(MappingStatus.approved);
		assertThat(mapping.getReviewer()).isSameAs(reviewer);
		assertThat(mapping.getReviewedAt()).isEqualTo(NOW_IN_DB);
		assertThat(mapping.getComment()).isEqualTo("CIS covers all listed items.");
		assertThat(item.id()).isEqualTo(mapping.getId());
		assertThat(item.status()).isEqualTo(MappingStatus.approved);
		assertThat(item.reviewerName()).isEqualTo("Synthetic Reviewer A");
	}

	@Test
	void approveWithoutCommentStoresNull() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		service.approve(mapping.getId(), reviewer.getId(), null);

		assertThat(mapping.getStatus()).isEqualTo(MappingStatus.approved);
		assertThat(mapping.getComment()).isNull();
	}

	@Test
	void approveWithBlankCommentStoresNull() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		service.approve(mapping.getId(), reviewer.getId(), "   \t ");

		assertThat(mapping.getComment()).isNull();
	}

	@Test
	void adminMayDecide() {
		AppUser admin = user("Synthetic data seeder", UserRole.admin, true, true);
		Mapping mapping = pendingMapping(true);
		givenUser(admin);
		givenMapping(mapping);

		service.approve(mapping.getId(), admin.getId(), null);

		assertThat(mapping.getReviewer()).isSameAs(admin);
	}

	@Test
	void realUserMayDecideSyntheticMapping() {
		AppUser realReviewer = user("Real Reviewer", UserRole.reviewer, true, false);
		Mapping mapping = pendingMapping(true);
		givenUser(realReviewer);
		givenMapping(mapping);

		service.approve(mapping.getId(), realReviewer.getId(), null);

		assertThat(mapping.getStatus()).isEqualTo(MappingStatus.approved);
	}

	// ---------------- reject and comments ----------------

	@Test
	void rejectRecordsDecisionWithReason() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		service.reject(mapping.getId(), reviewer.getId(), "CIS lacks the grievance contact details.");

		assertThat(mapping.getStatus()).isEqualTo(MappingStatus.rejected);
		assertThat(mapping.getReviewer()).isSameAs(reviewer);
		assertThat(mapping.getReviewedAt()).isEqualTo(NOW_IN_DB);
		assertThat(mapping.getComment()).isEqualTo("CIS lacks the grievance contact details.");
	}

	@Test
	void rejectWithoutCommentIs400AndTouchesNothing() {
		UUID mappingId = UUID.randomUUID();

		assertThatThrownBy(() -> service.reject(mappingId, reviewer.getId(), null))
				.isInstanceOf(CommentRequiredException.class);
		verifyNoInteractions(userRepository, mappingRepository, transactionSettings);
	}

	@Test
	void rejectWithBlankCommentIs400() {
		assertThatThrownBy(() -> service.reject(UUID.randomUUID(), reviewer.getId(), "   "))
				.isInstanceOf(CommentRequiredException.class);
		verifyNoInteractions(userRepository, mappingRepository, transactionSettings);
	}

	@Test
	void commentOverLimitIs400() {
		String tooLong = "x".repeat(MappingDecisionService.MAX_COMMENT_LENGTH + 1);

		assertThatThrownBy(() -> service.approve(UUID.randomUUID(), reviewer.getId(), tooLong))
				.isInstanceOf(CommentTooLongException.class)
				.hasMessageContaining("2001")
				.hasMessageContaining("2000");
		verifyNoInteractions(userRepository, mappingRepository, transactionSettings);
	}

	@Test
	void commentAtLimitIsAccepted() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);
		String atLimit = "x".repeat(MappingDecisionService.MAX_COMMENT_LENGTH);

		service.reject(mapping.getId(), reviewer.getId(), atLimit);

		assertThat(mapping.getComment()).hasSize(2000);
	}

	// ---------------- who may decide ----------------

	@Test
	void unknownUserIs404AndNothingIsLocked() {
		UUID unknown = UUID.randomUUID();
		when(userRepository.findById(unknown)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.approve(UUID.randomUUID(), unknown, null))
				.isInstanceOf(UserNotFoundException.class)
				.hasMessageContaining(unknown.toString());
		verifyNoInteractions(mappingRepository, transactionSettings);
	}

	@Test
	void inactiveUserIs403() {
		AppUser inactive = user("Synthetic Reviewer C (inactive)", UserRole.reviewer, false, true);
		givenUser(inactive);

		assertThatThrownBy(() -> service.approve(UUID.randomUUID(), inactive.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("inactive");
		verifyNoInteractions(mappingRepository, transactionSettings);
	}

	@Test
	void viewerIs403() {
		AppUser viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		givenUser(viewer);

		assertThatThrownBy(() -> service.approve(UUID.randomUUID(), viewer.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("role 'viewer'");
		verifyNoInteractions(mappingRepository, transactionSettings);
	}

	@Test
	void syntheticUserOnRealMappingIs403AndMappingStaysPending() {
		Mapping realMapping = pendingMapping(false);
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(realMapping.getId())).thenReturn(Optional.of(realMapping));

		assertThatThrownBy(() -> service.approve(realMapping.getId(), reviewer.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("synthetic");
		assertThat(realMapping.getStatus()).isEqualTo(MappingStatus.pending);
	}

	// ---------------- which mappings can be decided ----------------

	@Test
	void unknownMappingIs404() {
		UUID unknown = UUID.randomUUID();
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.approve(unknown, reviewer.getId(), null))
				.isInstanceOf(MappingNotFoundException.class)
				.hasMessageContaining(unknown.toString());
	}

	@Test
	void alreadyApprovedIs409WithWhoAndWhen() {
		Instant decidedAt = Instant.parse("2026-09-20T06:00:00Z");
		Mapping approved = decidedMapping(MappingStatus.approved, reviewer, decidedAt, "ok");
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(approved.getId())).thenReturn(Optional.of(approved));

		assertThatThrownBy(() -> service.reject(approved.getId(), reviewer.getId(), "changed my mind"))
				.isInstanceOfSatisfying(MappingAlreadyDecidedException.class, ex -> {
					ProblemDetail problem = ex.toProblemDetail();
					assertThat(problem.getStatus()).isEqualTo(409);
					assertThat(problem.getProperties())
							.containsEntry("mappingId", approved.getId())
							.containsEntry("currentStatus", MappingStatus.approved)
							.containsEntry("reviewedBy", "Synthetic Reviewer A")
							.containsEntry("reviewedAt", decidedAt);
				});
		assertThat(approved.getStatus()).isEqualTo(MappingStatus.approved);
		assertThat(approved.getComment()).isEqualTo("ok");
	}

	@Test
	void alreadyRejectedIs409() {
		Mapping rejected = decidedMapping(MappingStatus.rejected, reviewer, NOW_IN_DB, "wrong artifact");
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(rejected.getId())).thenReturn(Optional.of(rejected));

		assertThatThrownBy(() -> service.approve(rejected.getId(), reviewer.getId(), null))
				.isInstanceOf(MappingAlreadyDecidedException.class)
				.hasMessageContaining("already rejected");
		assertThat(rejected.getStatus()).isEqualTo(MappingStatus.rejected);
	}

	// ---------------- maker-checker ----------------

	@Test
	void creatorCannotApproveTheirOwnMapping() {
		Mapping mine = pendingMappingCreatedBy(reviewer);
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(mine.getId())).thenReturn(Optional.of(mine));

		assertThatThrownBy(() -> service.approve(mine.getId(), reviewer.getId(), null))
				.isInstanceOfSatisfying(MakerCheckerException.class, ex -> {
					assertThat(ex.getMessage()).isEqualTo("Synthetic Reviewer A created mapping " + mine.getId()
							+ "; another reviewer must approve or reject it.");
					assertThat(ex.toProblemDetail().getStatus()).isEqualTo(403);
					assertThat(ex.toProblemDetail().getProperties()).containsEntry("createdBy", "Synthetic Reviewer A");
				});
		assertThat(mine.getStatus()).isEqualTo(MappingStatus.pending);
	}

	@Test
	void creatorCannotRejectTheirOwnMappingEither() {
		Mapping mine = pendingMappingCreatedBy(reviewer);
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(mine.getId())).thenReturn(Optional.of(mine));

		assertThatThrownBy(() -> service.reject(mine.getId(), reviewer.getId(), "not needed"))
				.isInstanceOf(MakerCheckerException.class);
		assertThat(mine.getStatus()).isEqualTo(MappingStatus.pending);
	}

	@Test
	void anotherReviewerMayDecideIt() {
		AppUser creator = user("Synthetic Reviewer B", UserRole.reviewer, true, true);
		Mapping theirs = pendingMappingCreatedBy(creator);
		givenUser(reviewer);
		givenMapping(theirs);

		service.approve(theirs.getId(), reviewer.getId(), null);

		assertThat(theirs.getStatus()).isEqualTo(MappingStatus.approved);
		assertThat(theirs.getReviewer()).isSameAs(reviewer);
	}

	@Test
	void alreadyDecidedWinsOverMakerChecker() {
		Mapping decided = decidedMapping(MappingStatus.approved, user("Synthetic Reviewer B", UserRole.reviewer,
				true, true), NOW_IN_DB, null);
		org.springframework.test.util.ReflectionTestUtils.setField(decided, "createdBy", reviewer);
		givenUser(reviewer);
		when(mappingRepository.findByIdForUpdate(decided.getId())).thenReturn(Optional.of(decided));

		assertThatThrownBy(() -> service.reject(decided.getId(), reviewer.getId(), "late"))
				.isInstanceOf(MappingAlreadyDecidedException.class);
	}

	// ---------------- audit and locking ----------------

	@Test
	void auditActorAndLockTimeoutAreSetBeforeTheRowIsLocked() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		service.approve(mapping.getId(), reviewer.getId(), null);

		InOrder order = inOrder(transactionSettings, mappingRepository);
		order.verify(transactionSettings).auditActor(reviewer.getId());
		order.verify(transactionSettings).lockTimeout(MappingDecisionService.LOCK_TIMEOUT);
		order.verify(mappingRepository).findByIdForUpdate(mapping.getId());
		order.verify(mappingRepository).findQueueRowById(mapping.getId());
	}

	@Test
	void returnsTheMappingReadBackAfterTheDecision() {
		Mapping mapping = pendingMapping(true);
		givenUser(reviewer);
		givenMapping(mapping);

		service.approve(mapping.getId(), reviewer.getId(), null);

		verify(mappingRepository).findQueueRowById(mapping.getId());
	}

	// ---------------- helpers ----------------

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	/** Pending mapping that can be locked; the read-back reflects whatever decide() set. */
	private void givenMapping(Mapping mapping) {
		when(mappingRepository.findByIdForUpdate(mapping.getId())).thenReturn(Optional.of(mapping));
		lenient().when(mappingRepository.findQueueRowById(any())).thenAnswer(call -> Optional.of(
				new MappingQueueRow(mapping.getId(), mapping.getStatus(), mapping.getOrigin(),
						new BigDecimal("0.930"),
						mapping.getReviewer() == null ? null : mapping.getReviewer().getDisplayName(),
						mapping.getReviewedAt(), mapping.getComment(),
						"SYN-IRA/REG/2025/03", "Regulation 8(2)", "text", null, true,
						"SYN-CVP", ArtifactType.form, "CVP-C01", 1, "Customer Information Sheet", true,
						null, null, null, null, null, null, null, null, REQUIREMENT_ID, ARTIFACT_ID, null)));
	}
}
