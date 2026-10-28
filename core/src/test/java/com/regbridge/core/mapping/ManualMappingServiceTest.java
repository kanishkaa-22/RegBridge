package com.regbridge.core.mapping;

import static com.regbridge.core.TestEntities.pendingMapping;
import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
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

/** Service-layer unit tests, one per rule of creating a manual mapping. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class ManualMappingServiceTest {

	static final UUID REQUIREMENT_ID = UUID.fromString("e1e00000-0000-4000-8000-000000000001");
	static final UUID ARTIFACT_ID = UUID.fromString("e2e00000-0000-4000-8000-000000000002");


	/** 2026-10-10 05:00 UTC = 10:30 IST on 2026-10-10. */
	private static final Instant NOW = Instant.parse("2026-10-10T05:00:00Z");
	private static final LocalDate TODAY_IST = LocalDate.of(2026, 10, 10);

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private MappingCreateQueries queries;

	@Mock
	private MappingRepository mappingRepository;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser reviewerA = user("Synthetic Reviewer A", UserRole.reviewer, true, true);
	private final Requirement requirement = requirement(true, true);
	private final Artifact artifact = artifact(LocalDate.of(2024, 4, 1), null, true);

	private ManualMappingService service;

	@BeforeEach
	void setUp() {
		service = serviceAt(NOW);
	}

	// ---------------- input ----------------

	@Test
	void missingRequirementIdIs400AndNothingRuns() {
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateMappingRequest(null, UUID.randomUUID(), null)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'requirementId' is required.");
		assertThatThrownBy(() -> service.create(reviewerA.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'requirementId' is required.");
		verifyNoInteractions(userRepository, queries, transactionSettings);
	}

	@Test
	void missingArtifactIdIs400() {
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateMappingRequest(UUID.randomUUID(), null, null)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'artifactId' is required.");
	}

	@Test
	void noteOverTheLimitIs400AndBlankNoteBecomesNull() {
		String tooLong = "n".repeat(ManualMappingService.MAX_NOTE_LENGTH + 1);

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request(tooLong)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'note' has 2001 characters; the maximum is 2000.");
		assertThat(ManualMappingService.normalizeNote("   ")).isNull();
		assertThat(ManualMappingService.normalizeNote("  why  ")).isEqualTo("why");
	}

	// ---------------- who ----------------

	@Test
	void unknownInactiveAndViewerUsersAreRefused() {
		UUID unknown = UUID.randomUUID();
		when(userRepository.findById(unknown)).thenReturn(Optional.empty());
		AppUser inactive = user("Synthetic Reviewer C (inactive)", UserRole.reviewer, false, true);
		AppUser viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		givenUser(inactive);
		givenUser(viewer);

		assertThatThrownBy(() -> service.create(unknown, request(null))).isInstanceOf(UserNotFoundException.class);
		assertThatThrownBy(() -> service.create(inactive.getId(), request(null))).isInstanceOf(NotAllowedToReviewException.class);
		assertThatThrownBy(() -> service.create(viewer.getId(), request(null)))
				.isInstanceOf(NotAllowedToReviewException.class).hasMessageContaining("role 'viewer'");
		verifyNoInteractions(queries, transactionSettings);
	}

	// ---------------- requirement ----------------

	@Test
	void unknownRequirementIs404() {
		givenUser(reviewerA);
		when(queries.findRequirement(requirement.getId())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request(null)))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No requirement with id " + requirement.getId() + ".");
	}

	@Test
	void supersededRequirementIs422NamingTheCurrentVersion() {
		Requirement old = requirement(false, true);
		UUID current = UUID.randomUUID();
		givenUser(reviewerA);
		when(queries.findRequirement(old.getId())).thenReturn(Optional.of(old));
		when(queries.currentVersionOf(old.getId())).thenReturn(Optional.of(current));

		assertThatThrownBy(() -> service.create(reviewerA.getId(),
				new CreateMappingRequest(old.getId(), artifact.getId(), null)))
				.isInstanceOfSatisfying(RequirementSupersededException.class, ex -> {
					assertThat(ex.getStatus().value()).isEqualTo(422);
					assertThat(ex.getMessage()).contains("old wording; map the current version " + current);
					assertThat(ex.toProblemDetail().getProperties()).containsEntry("currentVersionId", current);
				});
		verify(queries, never()).insertManual(any(), any(), any(), any(), anyBoolean());
	}

	// ---------------- artifact ----------------

	@Test
	void unknownArtifactIs404() {
		givenUser(reviewerA);
		givenRequirement(requirement);
		when(queries.findArtifact(artifact.getId())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request(null)))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No artifact with id " + artifact.getId() + ".");
	}

	@Test
	void artifactExpiringTodayIsExpiredAndNamesTheVersionInForce() {
		Artifact v1 = artifact(LocalDate.of(2024, 4, 1), TODAY_IST, true);   // end date is exclusive
		Artifact v2 = artifact(TODAY_IST, null, true);
		ReflectionTestUtils.setField(v2, "version", 2);
		givenUser(reviewerA);
		givenRequirement(requirement);
		when(queries.findArtifact(v1.getId())).thenReturn(Optional.of(v1));
		when(queries.versionInForce(v1, TODAY_IST)).thenReturn(Optional.of(v2));

		assertThatThrownBy(() -> service.create(reviewerA.getId(),
				new CreateMappingRequest(requirement.getId(), v1.getId(), null)))
				.isInstanceOfSatisfying(ArtifactExpiredException.class, ex -> {
					assertThat(ex.getStatus().value()).isEqualTo(422);
					assertThat(ex.getMessage()).isEqualTo(
							"Artifact CVP-W01 v1 expired on 2026-10-10; version 2 is in force today (2026-10-10).");
					assertThat(ex.toProblemDetail().getProperties()).containsEntry("inForceVersionId", v2.getId());
				});
	}

	@Test
	void artifactExpiringTomorrowOrStartingLaterIsAllowed() {
		Artifact endsTomorrow = artifact(LocalDate.of(2024, 4, 1), TODAY_IST.plusDays(1), true);
		Artifact startsNextMonth = artifact(TODAY_IST.plusMonths(1), null, true);
		givenUser(reviewerA);
		givenRequirement(requirement);
		for (Artifact allowed : new Artifact[] {endsTomorrow, startsNextMonth}) {
			when(queries.findArtifact(allowed.getId())).thenReturn(Optional.of(allowed));
			givenInsertSucceeds(allowed);

			assertThat(service.create(reviewerA.getId(), new CreateMappingRequest(requirement.getId(), allowed.getId(), null)))
					.isNotNull();
		}
	}

	@Test
	void todayIsTheIndianDateNotTheUtcDate() {
		// 2026-03-31T20:00Z is 2026-04-01 01:30 in India: an artifact ending 2026-04-01 has expired there.
		service = serviceAt(Instant.parse("2026-03-31T20:00:00Z"));
		Artifact endsAprilFirst = artifact(LocalDate.of(2024, 4, 1), LocalDate.of(2026, 4, 1), true);
		givenUser(reviewerA);
		givenRequirement(requirement);
		when(queries.findArtifact(endsAprilFirst.getId())).thenReturn(Optional.of(endsAprilFirst));

		assertThatThrownBy(() -> service.create(reviewerA.getId(),
				new CreateMappingRequest(requirement.getId(), endsAprilFirst.getId(), null)))
				.isInstanceOf(ArtifactExpiredException.class)
				.hasMessageContaining("today (2026-04-01)");
	}

	// ---------------- synthetic vs real ----------------

	@Test
	void syntheticRequirementAndRealArtifactIs422() {
		Artifact real = artifact(LocalDate.of(2024, 4, 1), null, false);
		givenUser(reviewerA);
		givenRequirement(requirement);
		when(queries.findArtifact(real.getId())).thenReturn(Optional.of(real));

		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateMappingRequest(requirement.getId(), real.getId(), null)))
				.isInstanceOfSatisfying(SyntheticRealMixException.class,
						ex -> assertThat(ex.getStatus().value()).isEqualTo(422));
	}

	@Test
	void syntheticUserCannotCreateARealMapping() {
		Requirement realRequirement = requirement(true, false);
		Artifact realArtifact = artifact(LocalDate.of(2024, 4, 1), null, false);
		givenUser(reviewerA);
		when(queries.findRequirement(realRequirement.getId())).thenReturn(Optional.of(realRequirement));
		when(queries.findArtifact(realArtifact.getId())).thenReturn(Optional.of(realArtifact));

		assertThatThrownBy(() -> service.create(reviewerA.getId(),
				new CreateMappingRequest(realRequirement.getId(), realArtifact.getId(), null)))
				.isInstanceOf(NotAllowedToReviewException.class)
				.hasMessageContaining("cannot create a real mapping");
		verifyNoInteractions(transactionSettings);
	}

	// ---------------- insert ----------------

	@Test
	void duplicatePairIs409NamingTheExistingMapping() {
		Mapping existing = pendingMapping(true);
		givenUser(reviewerA);
		givenRequirement(requirement);
		givenArtifact(artifact);
		when(queries.insertManual(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
		when(queries.findByPair(requirement.getId(), artifact.getId())).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request(null)))
				.isInstanceOfSatisfying(MappingAlreadyExistsException.class, ex -> {
					assertThat(ex.getStatus().value()).isEqualTo(409);
					assertThat(ex.getMessage()).isEqualTo("Requirement 'Regulation 14(2)' is already mapped to artifact "
							+ "CVP-W01 v1 (mapping " + existing.getId() + ", status pending).");
					assertThat(ex.toProblemDetail().getProperties())
							.containsEntry("existingMappingId", existing.getId())
							.containsEntry("existingStatus", MappingStatus.pending)
							.containsEntry("existingOrigin", MappingOrigin.ai_suggested);
				});
		verify(mappingRepository, never()).findQueueRowById(any());
	}

	@Test
	void createsAPendingManualMappingWithTheCreatorAndTrimmedNote() {
		givenUser(reviewerA);
		givenRequirement(requirement);
		givenArtifact(artifact);
		UUID id = givenInsertSucceeds(artifact);

		MappingQueueItem created = service.create(reviewerA.getId(), request("  Wording covers the claim steps.  "));

		verify(queries).insertManual(requirement.getId(), artifact.getId(), reviewerA.getId(),
				"Wording covers the claim steps.", true);
		assertThat(created.id()).isEqualTo(id);
		assertThat(created.origin()).isEqualTo(MappingOrigin.manual);
		assertThat(created.status()).isEqualTo(MappingStatus.pending);
	}

	@Test
	void auditActorIsSetBeforeTheInsert() {
		givenUser(reviewerA);
		givenRequirement(requirement);
		givenArtifact(artifact);
		givenInsertSucceeds(artifact);

		service.create(reviewerA.getId(), request(null));

		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(transactionSettings).lockTimeout(ManualMappingService.LOCK_TIMEOUT);
		order.verify(queries).insertManual(any(), any(), eq(reviewerA.getId()), any(), anyBoolean());
	}

	// ---------------- helpers ----------------

	private ManualMappingService serviceAt(Instant now) {
		return new ManualMappingService(new ReviewerAccess(userRepository), queries, mappingRepository,
				transactionSettings, new BusinessDate(Clock.fixed(now, ZoneOffset.UTC)));
	}

	private CreateMappingRequest request(String note) {
		return new CreateMappingRequest(requirement.getId(), artifact.getId(), note);
	}

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	private void givenRequirement(Requirement r) {
		when(queries.findRequirement(r.getId())).thenReturn(Optional.of(r));
	}

	private void givenArtifact(Artifact a) {
		when(queries.findArtifact(a.getId())).thenReturn(Optional.of(a));
	}

	private UUID givenInsertSucceeds(Artifact a) {
		UUID id = UUID.randomUUID();
		when(queries.insertManual(eq(requirement.getId()), eq(a.getId()), any(), any(), anyBoolean()))
				.thenReturn(Optional.of(id));
		when(mappingRepository.findQueueRowById(id)).thenReturn(Optional.of(new MappingQueueRow(id, MappingStatus.pending,
				MappingOrigin.manual, (BigDecimal) null, null, null, null, "SYN-IRA/REG/2025/03", "Regulation 14(2)",
				"text", null, true, "SYN-CVP", ArtifactType.form, "CVP-W01", a.getVersion(), "Wording", true,
				"Synthetic Reviewer A", null, null, null, null, null, null, null, REQUIREMENT_ID, ARTIFACT_ID, null)));
		return id;
	}

	private static Requirement requirement(boolean current, boolean synthetic) {
		Requirement r = instantiate(Requirement.class);
		ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "section", "Regulation 14(2)");
		ReflectionTestUtils.setField(r, "current", current);
		ReflectionTestUtils.setField(r, "synthetic", synthetic);
		return r;
	}

	private static Artifact artifact(LocalDate effective, LocalDate expiration, boolean synthetic) {
		Artifact a = instantiate(Artifact.class);
		ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(a, "type", ArtifactType.form);
		ReflectionTestUtils.setField(a, "artifactCode", "CVP-W01");
		ReflectionTestUtils.setField(a, "version", 1);
		ReflectionTestUtils.setField(a, "effectiveDate", effective);
		ReflectionTestUtils.setField(a, "expirationDate", expiration);
		ReflectionTestUtils.setField(a, "synthetic", synthetic);
		return a;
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
