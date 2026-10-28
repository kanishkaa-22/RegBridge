package com.regbridge.core.imports;

import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.mapping.CommentRequiredException;
import com.regbridge.core.mapping.SyntheticRealMixException;
import com.regbridge.core.requirement.Regulation;
import com.regbridge.core.requirement.Regulator;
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

/** Service-layer unit tests for creating and deciding imports. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class ImportServiceTest {

	private static final Instant NOW = Instant.parse("2026-10-13T05:00:00Z");

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private ImportQueries queries;

	@Mock
	private ImportBatchRepository repository;

	@Mock
	private ImportReadService reads;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser reviewerA = user("Synthetic Reviewer A", UserRole.reviewer, true, true);
	private final AppUser reviewerB = user("Synthetic Reviewer B", UserRole.reviewer, true, true);
	private final ImportQueries.DocumentHead document = new ImportQueries.DocumentHead(UUID.randomUUID(), "a".repeat(64),
			"text/plain", "https://regulator.example.invalid/a", NOW, true);
	private final Regulation regulation = regulation(true);

	private ImportService service;

	@BeforeEach
	void setUp() {
		service = new ImportService(new ReviewerAccess(userRepository), queries, repository, reads, transactionSettings,
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	// ---------------- create ----------------

	@Test
	void missingDocumentOrTargetIs400AndNothingRuns() {
		assertThatThrownBy(() -> service.create(reviewerA.getId(), null))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'documentId' is required.");
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateImportRequest(document.id(), null, null, items(), null)))
				.hasMessage("Give exactly one of 'regulationId' (a new version) and 'newRegulation'.");
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateImportRequest(document.id(), regulation.getId(),
				newRegulation("x", "https://x.invalid/"), items(), null)))
				.hasMessage("Give exactly one of 'regulationId' (a new version) and 'newRegulation'.");
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateImportRequest(document.id(), null,
				newRegulation(" ", "https://x.invalid/"), items(), null)))
				.hasMessage("Field 'newRegulation.citation' is required.");
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateImportRequest(document.id(), null,
				newRegulation("SYN/1", "regulator.example.invalid"), items(), null)))
				.hasMessageContaining("'newRegulation.url' must be an http or https URL");
		verifyNoInteractions(userRepository, queries, transactionSettings);
	}

	@Test
	void unknownDocumentOrRegulationIs404AndAKnownCitationIs409() {
		givenUser(reviewerA);
		when(queries.document(document.id())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.create(reviewerA.getId(), request()))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No document with id " + document.id() + ".");

		when(queries.document(document.id())).thenReturn(Optional.of(document));
		when(queries.regulation(regulation.getId())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.create(reviewerA.getId(), request()))
				.isInstanceOf(ResourceNotFoundException.class).hasMessage("No regulation with id " + regulation.getId() + ".");

		Regulator regulator = regulator(true);
		UUID existing = UUID.randomUUID();
		when(queries.regulatorByCode("SYN-IRA")).thenReturn(Optional.of(regulator));
		when(queries.regulationByCitation(regulator.getId(), "SYN/1")).thenReturn(Optional.of(existing));
		assertThatThrownBy(() -> service.create(reviewerA.getId(), new CreateImportRequest(document.id(), null,
				newRegulation("SYN/1", "https://x.invalid/"), items(), null)))
				.isInstanceOf(RegulationAlreadyExistsException.class).hasMessageContaining(existing.toString());
		verifyNoInteractions(transactionSettings);
	}

	@Test
	void realAndSyntheticNeverMix() {
		givenUser(reviewerA);
		ImportQueries.DocumentHead real = new ImportQueries.DocumentHead(document.id(), document.sha256(), "text/plain",
				document.sourceUrl(), NOW, false);
		when(queries.document(document.id())).thenReturn(Optional.of(real));
		assertThatThrownBy(() -> service.create(reviewerA.getId(), request())).isInstanceOf(NotAllowedToReviewException.class);

		AppUser realReviewer = user("Real Reviewer", UserRole.reviewer, true, false);
		givenUser(realReviewer);
		when(queries.regulation(regulation.getId())).thenReturn(Optional.of(regulation));   // synthetic
		assertThatThrownBy(() -> service.create(realReviewer.getId(), request()))
				.isInstanceOf(SyntheticRealMixException.class)
				.hasMessage("The document is real but the regulation is synthetic test data.");
	}

	@Test
	void aDocumentImportedByAConfirmedBatchIs409() {
		givenUser(reviewerA);
		UUID confirmed = UUID.randomUUID();
		when(queries.document(document.id())).thenReturn(Optional.of(document));
		when(queries.confirmedBatchForDocument(document.id())).thenReturn(Optional.of(confirmed));

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request()))
				.isInstanceOf(DocumentAlreadyImportedException.class).hasMessageContaining(confirmed.toString());
	}

	@Test
	void pendingBatchIsCheckedUnderTheRegulationLockAndBlocksASecondOne() {
		givenCreatable();
		UUID pending = UUID.randomUUID();
		when(queries.pendingBatchForRegulation(regulation.getId())).thenReturn(Optional.of(pending));

		assertThatThrownBy(() -> service.create(reviewerA.getId(), request()))
				.isInstanceOf(ImportPendingExistsException.class)
				.hasMessage("Regulation SYN-IRA/REG/2025/03 already has a pending import (" + pending
						+ "); confirm, reject or cancel it first.");
		InOrder order = inOrder(transactionSettings, queries);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(queries).lock(regulation.getId().toString());
		order.verify(queries).pendingBatchForRegulation(regulation.getId());
		verify(queries, never()).insertBatch(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean());
	}

	@Test
	void createInsertsTheBatchAndItsClassifiedItemsAsTheMaker() {
		givenCreatable();
		UUID batchId = UUID.randomUUID();
		when(queries.pendingBatchForRegulation(regulation.getId())).thenReturn(Optional.empty());
		when(queries.insertBatch(document.id(), regulation.getId(), null, null, reviewerA.getId(), false, true))
				.thenReturn(batchId);

		service.create(reviewerA.getId(), request());

		// the verbatim check ran (the mocked document has no extracted pages: nothing to compare with)
		verify(queries).insertItem(eq(batchId), eq(new ImportClassifier.Classified(1, "Regulation 11(4)", "[FICTITIOUS] new",
				null, ImportItemAction.new_, null)), argThat(result -> result.status() == VerbatimCheck.Status.not_checked),
				anyBoolean(), isNull(), isNull(), eq(List.of()), eq(false), eq(true));
		verify(reads).get(batchId);
	}

	// ---------------- decide ----------------

	@Test
	void theMakerCantConfirmOrRejectAndOnlyTheMakerCanCancel() {
		ImportBatch batch = batch(ImportStatus.pending, reviewerA);
		givenUser(reviewerA);
		givenUser(reviewerB);
		when(repository.findByIdForUpdate(batch.getId())).thenReturn(Optional.of(batch));

		assertThatThrownBy(() -> service.confirm(batch.getId(), reviewerA.getId(), null))
				.isInstanceOf(ImportMakerCheckerException.class)
				.hasMessage("Synthetic Reviewer A created import " + batch.getId() + "; another reviewer must confirm or reject it.");
		assertThatThrownBy(() -> service.reject(batch.getId(), reviewerA.getId(), "No."))
				.isInstanceOf(ImportMakerCheckerException.class);
		assertThatThrownBy(() -> service.cancel(batch.getId(), reviewerB.getId(), null))
				.isInstanceOf(NotImportCreatorException.class);
		assertThat(batch.getStatus()).isEqualTo(ImportStatus.pending);

		service.cancel(batch.getId(), reviewerA.getId(), "  Wrong document.  ");
		assertThat(batch.getStatus()).isEqualTo(ImportStatus.cancelled);
		assertThat(batch.getReviewer()).isSameAs(reviewerA);
		assertThat(batch.getReviewComment()).isEqualTo("Wrong document.");
	}

	@Test
	void decidedBatchIs409AndRejectionNeedsAReasonBeforeAnyLookup() {
		assertThatThrownBy(() -> service.reject(UUID.randomUUID(), reviewerB.getId(), " "))
				.isInstanceOf(CommentRequiredException.class);
		verifyNoInteractions(userRepository, repository);

		givenUser(reviewerB);
		ImportBatch confirmed = batch(ImportStatus.confirmed, reviewerA);
		when(repository.findByIdForUpdate(confirmed.getId())).thenReturn(Optional.of(confirmed));
		assertThatThrownBy(() -> service.confirm(confirmed.getId(), reviewerB.getId(), null))
				.isInstanceOf(ImportAlreadyDecidedException.class).hasMessageContaining("is already confirmed");
	}

	@Test
	void signOffReasonsAreTrimmedAndEachNeedsAnItemAndAReasonOnce() {
		UUID item = UUID.randomUUID();
		assertThat(ImportService.signOffReasons(List.of(new ImportService.SignOff(item, "  Same as page 7.  "))))
				.containsExactly(java.util.Map.entry(item, "Same as page 7."));
		assertThat(ImportService.signOffReasons(null)).isEmpty();
		assertThatThrownBy(() -> ImportService.signOffReasons(List.of(new ImportService.SignOff(null, "x"))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("'itemId'");
		assertThatThrownBy(() -> ImportService.signOffReasons(List.of(new ImportService.SignOff(item, "  "))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("'reason' is required");
		assertThatThrownBy(() -> ImportService.signOffReasons(List.of(new ImportService.SignOff(item, "x".repeat(2001)))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("longer than 2000");
		assertThatThrownBy(() -> ImportService.signOffReasons(List.of(new ImportService.SignOff(item, "a"),
				new ImportService.SignOff(item, "b"))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("signed off twice");
	}

	@Test
	void anItemTheVerbatimCheckCouldNotConfirmNeedsTheCheckersSignOffAndOnlySuchItemsTakeOne() {
		ImportBatch batch = batch(ImportStatus.pending, reviewerA);
		givenUser(reviewerB);
		when(repository.findByIdForUpdate(batch.getId())).thenReturn(Optional.of(batch));
		ImportQueries.StoredItem found = stored(1, "Regulation 11(4)", ImportItemAction.new_, null);
		ImportQueries.StoredItem notFound = new ImportQueries.StoredItem(UUID.randomUUID(), 2, "Regulation 11(5)", "text",
				null, ImportItemAction.new_, null, VerbatimCheck.Status.not_found, List.of());
		ImportQueries.StoredItem notChecked = new ImportQueries.StoredItem(UUID.randomUUID(), 3, "Regulation 11(6)", "text",
				null, ImportItemAction.new_, null, VerbatimCheck.Status.not_checked, List.of());
		when(queries.items(batch.getId())).thenReturn(List.of(found, notFound, notChecked));

		assertThatThrownBy(() -> service.confirm(batch.getId(), reviewerB.getId(), null,
				List.of(new ImportService.SignOff(notFound.id(), "Compared with page 3."))))
				.isInstanceOf(VerbatimSignOffMissingException.class)
				.hasMessageContaining("could not confirm the text of Regulation 11(6)");
		assertThatThrownBy(() -> service.confirm(batch.getId(), reviewerB.getId(), null,
				List.of(new ImportService.SignOff(found.id(), "Looks right."))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("needs no sign-off");
		assertThatThrownBy(() -> service.confirm(batch.getId(), reviewerB.getId(), null,
				List.of(new ImportService.SignOff(UUID.randomUUID(), "?"))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("not an item of this batch");
		verify(queries, never()).insertItemCheck(any(), any(), any(), anyBoolean());
		assertThat(batch.getStatus()).isEqualTo(ImportStatus.pending);
	}

	@Test
	void staleWhenAMatchedRequirementIsNoLongerCurrentOrANewSectionAppeared() {
		UUID r111 = UUID.randomUUID();
		UUID r113 = UUID.randomUUID();
		UUID appeared = UUID.randomUUID();
		List<ImportQueries.StoredItem> items = List.of(
				stored(1, "Regulation 11(1)", ImportItemAction.changed, r111),
				stored(2, "Regulation 11(5)", ImportItemAction.changed, r113),     // renumbered from 11(3)
				stored(3, "Regulation 11(3)", ImportItemAction.new_, null),        // reuses 11(3): fine, it is ending
				stored(4, "Regulation 11(4)", ImportItemAction.new_, null));

		assertThat(ImportService.staleSections(items, List.of(current(r111, "Regulation 11(1)"),
				current(r113, "Regulation 11(3)")))).isEmpty();
		assertThat(ImportService.staleSections(items, List.of(current(r113, "Regulation 11(3)"),
				current(appeared, "regulation 11(4)"))))
				.containsExactly("Regulation 11(1)", "Regulation 11(4)");
	}

	// ---------------- helpers ----------------

	private void givenCreatable() {
		givenUser(reviewerA);
		when(queries.document(document.id())).thenReturn(Optional.of(document));
		when(queries.confirmedBatchForDocument(document.id())).thenReturn(Optional.empty());
		when(queries.regulation(regulation.getId())).thenReturn(Optional.of(regulation));
		when(queries.currentRequirements(regulation.getId())).thenReturn(List.of());
	}

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}

	private CreateImportRequest request() {
		return new CreateImportRequest(document.id(), regulation.getId(), null, items(), null);
	}

	private static List<CreateImportRequest.Item> items() {
		return List.of(new CreateImportRequest.Item("Regulation 11(4)", "[FICTITIOUS] new", null, null, null));
	}

	private static CreateImportRequest.NewRegulation newRegulation(String citation, String url) {
		return new CreateImportRequest.NewRegulation("SYN-IRA", citation, "[FICTITIOUS] Title", null, null, null, url);
	}

	private static ImportQueries.StoredItem stored(int position, String section, ImportItemAction action, UUID matched) {
		return new ImportQueries.StoredItem(UUID.randomUUID(), position, section, "text", null, action, matched,
				action == ImportItemAction.retire ? null : VerbatimCheck.Status.found, List.of());
	}

	private static ImportClassifier.Current current(UUID id, String section) {
		return new ImportClassifier.Current(id, section, "text");
	}

	private ImportBatch batch(ImportStatus status, AppUser createdBy) {
		ImportBatch b = instantiate(ImportBatch.class);
		ReflectionTestUtils.setField(b, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(b, "regulationId", regulation.getId());
		ReflectionTestUtils.setField(b, "status", status);
		ReflectionTestUtils.setField(b, "createdBy", createdBy);
		ReflectionTestUtils.setField(b, "synthetic", true);
		return b;
	}

	private static Regulation regulation(boolean synthetic) {
		Regulation r = instantiate(Regulation.class);
		ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "citation", "SYN-IRA/REG/2025/03");
		ReflectionTestUtils.setField(r, "synthetic", synthetic);
		return r;
	}

	private static Regulator regulator(boolean synthetic) {
		Regulator r = instantiate(Regulator.class);
		ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(r, "code", "SYN-IRA");
		ReflectionTestUtils.setField(r, "synthetic", synthetic);
		return r;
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
