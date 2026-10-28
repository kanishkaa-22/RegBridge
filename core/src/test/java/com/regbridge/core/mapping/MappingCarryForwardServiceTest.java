package com.regbridge.core.mapping;

import static com.regbridge.core.TestEntities.decidedMapping;
import static com.regbridge.core.TestEntities.pendingMapping;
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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.artifact.Artifact;
import com.regbridge.core.artifact.ArtifactType;
import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.requirement.Requirement;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.AppUserRepository;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

/** Service-layer unit tests, one per rule of carrying a mapping forward. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class MappingCarryForwardServiceTest {

	static final UUID REQUIREMENT_ID = UUID.fromString("e1e00000-0000-4000-8000-000000000001");
	static final UUID ARTIFACT_ID = UUID.fromString("e2e00000-0000-4000-8000-000000000002");


	/** 2026-10-11 05:00 UTC = 10:30 IST on 2026-10-11. */
	private static final Instant NOW = Instant.parse("2026-10-11T05:00:00Z");
	private static final LocalDate TODAY_IST = LocalDate.of(2026, 10, 11);

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private MappingCreateQueries queries;

	@Mock
	private MappingRepository mappingRepository;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser reviewerA = user("Synthetic Reviewer A", UserRole.reviewer, true, true);
	private final AppUser reviewerB = user("Synthetic Reviewer B", UserRole.reviewer, true, true);
	private final Requirement oldWording = requirement(false, "Regulation 11(3)");
	private final Requirement newWording = requirement(true, "Regulation 11(3)");
	private final Artifact v1 = artifact(1, LocalDate.of(2026, 4, 1));
	private final Artifact v2 = artifact(2, null);

	private MappingCarryForwardService service;

	@BeforeEach
	void setUp() {
		service = new MappingCarryForwardService(new ReviewerAccess(userRepository), queries, mappingRepository,
				transactionSettings, new BusinessDate(Clock.fixed(NOW, ZoneOffset.UTC)));
	}

	@Test
	void noteOverTheLimitIs400AndNothingRuns() {
		assertThatThrownBy(() -> service.carryForward(UUID.randomUUID(), reviewerA.getId(),
				new CarryForwardRequest("n".repeat(2001))))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'note' has 2001 characters; the maximum is 2000.");
		verifyNoInteractions(userRepository, queries, transactionSettings);
	}

	@Test
	void viewerIsRefusedBeforeAnyLookup() {
		AppUser viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		givenUser(viewer);

		assertThatThrownBy(() -> service.carryForward(UUID.randomUUID(), viewer.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class);
		verifyNoInteractions(queries, transactionSettings);
	}

	@Test
	void unknownSourceIs404() {
		givenUser(reviewerA);
		UUID unknown = UUID.randomUUID();
		when(queries.findMapping(unknown)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.carryForward(unknown, reviewerA.getId(), null))
				.isInstanceOf(MappingNotFoundException.class);
	}

	@Test
	void onlyAnApprovedMappingCanBeCarriedForward() {
		givenUser(reviewerA);
		Mapping pending = pendingMapping(true);
		Mapping rejected = decidedMapping(MappingStatus.rejected, reviewerB, NOW, "No.");
		when(queries.findMapping(pending.getId())).thenReturn(Optional.of(pending));
		when(queries.findMapping(rejected.getId())).thenReturn(Optional.of(rejected));

		assertThatThrownBy(() -> service.carryForward(pending.getId(), reviewerA.getId(), null))
				.isInstanceOf(NotCarriableException.class)
				.hasMessage("Mapping " + pending.getId() + " is pending; only an approved mapping can be carried forward.");
		assertThatThrownBy(() -> service.carryForward(rejected.getId(), reviewerA.getId(), null))
				.isInstanceOf(NotCarriableException.class).hasMessageContaining("is rejected");
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void syntheticReviewerCannotCarryARealMappingForward() {
		givenUser(reviewerA);
		Mapping real = approved(oldWording, v1);
		ReflectionTestUtils.setField(real, "synthetic", false);
		when(queries.findMapping(real.getId())).thenReturn(Optional.of(real));

		assertThatThrownBy(() -> service.carryForward(real.getId(), reviewerA.getId(), null))
				.isInstanceOf(NotAllowedToReviewException.class);
	}

	@Test
	void sourceOnTheCurrentWordingAndTheNewestVersionHasNothingToCarryForwardTo() {
		givenUser(reviewerA);
		Mapping current = approved(newWording, v2);
		givenTargets(current, newWording, v2);

		assertThatThrownBy(() -> service.carryForward(current.getId(), reviewerA.getId(), null))
				.isInstanceOf(NothingToCarryForwardException.class)
				.hasMessage("Mapping " + current.getId() + ": it already uses the current wording of Regulation 11(3) "
						+ "and the newest version of ECP-W01 (v2).");
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void everyVersionExpiredIs422ArtifactExpired() {
		givenUser(reviewerA);
		Mapping source = approved(oldWording, v1);
		when(queries.findMapping(source.getId())).thenReturn(Optional.of(source));
		when(queries.currentVersionOf(oldWording.getId())).thenReturn(Optional.of(newWording.getId()));
		when(queries.findRequirement(newWording.getId())).thenReturn(Optional.of(newWording));
		when(queries.newestNotExpired(v1, TODAY_IST)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.carryForward(source.getId(), reviewerA.getId(), null))
				.isInstanceOf(ArtifactExpiredException.class)
				.hasMessage("Artifact ECP-W01 v1 expired on 2026-04-01; no version is in force today (2026-10-11).");
	}

	@Test
	void requirementWithoutCurrentWordingIs422() {
		givenUser(reviewerA);
		Mapping source = approved(oldWording, v1);
		when(queries.findMapping(source.getId())).thenReturn(Optional.of(source));
		when(queries.currentVersionOf(oldWording.getId())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.carryForward(source.getId(), reviewerA.getId(), null))
				.isInstanceOf(NothingToCarryForwardException.class).hasMessageContaining("has no current wording");
	}

	@Test
	void carriesToTheNewestWordingAndVersionAsTheCreatorWithTheTrimmedNote() {
		givenUser(reviewerA);
		Mapping source = approved(oldWording, v1);
		givenTargets(source, newWording, v2);
		UUID id = UUID.randomUUID();
		when(queries.insertCarriedForward(newWording.getId(), v2.getId(), reviewerA.getId(), "Still covered.",
				source.getId(), true)).thenReturn(Optional.of(id));
		when(mappingRepository.findQueueRowById(id)).thenReturn(Optional.of(new MappingQueueRow(id, MappingStatus.pending,
				MappingOrigin.carried_forward, null, null, null, null, "SYN-IRA/REG/2025/03", "Regulation 11(3)", "text", null,
				true, "SYN-ECP", ArtifactType.form, "ECP-W01", 2, "Wording", true, "Synthetic Reviewer A",
				"Still covered.", source.getId(), null, null, null, null, null, REQUIREMENT_ID, ARTIFACT_ID, null)));

		MappingQueueItem item = service.carryForward(source.getId(), reviewerA.getId(),
				new CarryForwardRequest("  Still covered.  "));

		assertThat(item.origin()).isEqualTo(MappingOrigin.carried_forward);
		assertThat(item.status()).isEqualTo(MappingStatus.pending);
		assertThat(item.carriedForwardFrom()).isEqualTo(source.getId());
		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(transactionSettings).lockTimeout(MappingCarryForwardService.LOCK_TIMEOUT);
		order.verify(queries).insertCarriedForward(any(), any(), any(), any(), any(), anyBoolean());
	}

	@Test
	void targetPairWithAMappingAlreadyIs409NamingIt() {
		givenUser(reviewerA);
		Mapping source = approved(oldWording, v1);
		givenTargets(source, newWording, v2);
		Mapping existing = pendingMapping(true);
		when(queries.insertCarriedForward(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
		when(queries.findByPair(newWording.getId(), v2.getId())).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> service.carryForward(source.getId(), reviewerA.getId(), null))
				.isInstanceOf(MappingAlreadyExistsException.class)
				.hasMessage("Requirement 'Regulation 11(3)' is already mapped to artifact ECP-W01 v2 (mapping "
						+ existing.getId() + ", status pending).");
		verify(mappingRepository, never()).findQueueRowById(any());
	}

	// ---------------- helpers ----------------

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	private void givenTargets(Mapping source, Requirement requirement, Artifact artifact) {
		when(queries.findMapping(source.getId())).thenReturn(Optional.of(source));
		when(queries.currentVersionOf(source.getRequirement().getId())).thenReturn(Optional.of(requirement.getId()));
		when(queries.findRequirement(requirement.getId())).thenReturn(Optional.of(requirement));
		when(queries.newestNotExpired(source.getArtifact(), TODAY_IST)).thenReturn(Optional.of(artifact));
	}

	private Mapping approved(Requirement requirement, Artifact artifact) {
		Mapping mapping = decidedMapping(MappingStatus.approved, reviewerB, NOW, null);
		ReflectionTestUtils.setField(mapping, "requirement", requirement);
		ReflectionTestUtils.setField(mapping, "artifact", artifact);
		return mapping;
	}

	private static Requirement requirement(boolean current, String section) {
		Requirement r = instantiate(Requirement.class);
		ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "section", section);
		ReflectionTestUtils.setField(r, "current", current);
		ReflectionTestUtils.setField(r, "synthetic", true);
		return r;
	}

	private static Artifact artifact(int version, LocalDate expiration) {
		Artifact a = instantiate(Artifact.class);
		ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(a, "type", ArtifactType.form);
		ReflectionTestUtils.setField(a, "artifactCode", "ECP-W01");
		ReflectionTestUtils.setField(a, "version", version);
		ReflectionTestUtils.setField(a, "effectiveDate", version == 1 ? LocalDate.of(2024, 4, 1) : LocalDate.of(2026, 4, 1));
		ReflectionTestUtils.setField(a, "expirationDate", expiration);
		ReflectionTestUtils.setField(a, "synthetic", true);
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
