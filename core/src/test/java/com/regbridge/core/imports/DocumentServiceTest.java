package com.regbridge.core.imports;

import static com.regbridge.core.TestEntities.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.AppUserRepository;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import com.regbridge.core.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Service-layer unit tests, one per rule of uploading a document. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

	private static final Instant NOW = Instant.parse("2026-10-13T05:00:00.123456789Z");
	private static final String URL = "https://regulator.example.invalid/circular";
	private static final byte[] TEXT = "[FICTITIOUS] circular".getBytes(StandardCharsets.UTF_8);

	@Mock
	private AppUserRepository userRepository;

	@Mock
	private DocumentStore store;

	@Mock
	private DataKind dataKind;

	@Mock
	private TransactionSettings transactionSettings;

	private final AppUser reviewerA = user("Synthetic Reviewer A", UserRole.reviewer, true, true);

	private DocumentService service;

	@BeforeEach
	void setUp() {
		service = new DocumentService(new ReviewerAccess(userRepository), store, dataKind, transactionSettings,
				Clock.fixed(NOW, ZoneOffset.UTC), 64);
	}

	@Test
	void emptyTooLargeBadUrlAndUnsupportedFormatAreRefusedBeforeAnyLookup() {
		assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(new byte[0], "a", URL, null)))
				.isInstanceOf(InvalidInputException.class).hasMessage("Part 'file' is required and must not be empty.");
		assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(new byte[65], "a", URL, null)))
				.isInstanceOf(DocumentTooLargeException.class).hasMessage("The document has 65 bytes; the maximum is 64.");
		for (String bad : new String[] {null, " ", "ftp://x.invalid/a", "/relative", "https://"}) {
			assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(TEXT, "a", bad, null)))
					.as(String.valueOf(bad)).isInstanceOf(InvalidInputException.class).hasMessageContaining("sourceUrl");
		}
		assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(new byte[] {(byte) 0xff, 0}, "a", URL, null)))
				.isInstanceOf(UnsupportedDocumentFormatException.class);
		verifyNoInteractions(userRepository, store, dataKind, transactionSettings);
	}

	@Test
	void viewerIsRefused() {
		AppUser viewer = user("Synthetic Viewer", UserRole.viewer, true, true);
		when(userRepository.findById(viewer.getId())).thenReturn(Optional.of(viewer));

		assertThatThrownBy(() -> service.upload(viewer.getId(), new DocumentService.Upload(TEXT, "a", URL, null)))
				.isInstanceOf(NotAllowedToReviewException.class);
		verifyNoInteractions(store);
	}

	@Test
	void aSyntheticUserCannotUploadIntoARealDatabase() {
		givenUser(reviewerA);
		when(dataKind.real()).thenReturn(true);

		assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(TEXT, "a", URL, null)))
				.isInstanceOf(NotAllowedToReviewException.class).hasMessageContaining("cannot upload, import or decide real");
		verifyNoInteractions(store, transactionSettings);
	}

	@Test
	void storesTheHashTheDetectedTypeTheBareFileNameAndNowAsTheUploader() {
		givenUser(reviewerA);
		UUID id = UUID.randomUUID();
		ArgumentCaptor<DocumentStore.NewDocument> stored = ArgumentCaptor.forClass(DocumentStore.NewDocument.class);
		when(store.store(stored.capture())).thenReturn(Optional.of(id));
		when(store.find(id)).thenReturn(Optional.of(new DocumentItem(id, "x", TEXT.length, "text/plain", "circular.txt", URL,
				NOW, null, NOW, DocumentText.Status.extracted, 1, 1, 0, List.of(), true)));

		service.upload(reviewerA.getId(), new DocumentService.Upload(TEXT, "C:\\Users\\me\\circular.txt", " " + URL + " ", null));

		DocumentStore.NewDocument document = stored.getValue();
		assertThat(document.sha256()).isEqualTo(DocumentService.sha256(TEXT)).matches("[0-9a-f]{64}");
		assertThat(document.contentType()).isEqualTo("text/plain");
		assertThat(document.fileName()).isEqualTo("circular.txt");
		assertThat(document.sourceUrl()).isEqualTo(URL);
		assertThat(document.retrievedAt()).isEqualTo(Instant.parse("2026-10-13T05:00:00.123456Z"));   // microseconds
		assertThat(document.synthetic()).isTrue();
		// its text, extracted before storing and stored with it: plain text is one page
		assertThat(document.textExtraction()).isEqualTo(DocumentText.Status.extracted);
		assertThat(document.pageCount()).isEqualTo(1);
		InOrder order = inOrder(transactionSettings, store);
		order.verify(transactionSettings).auditActor(reviewerA.getId());
		order.verify(store).store(any());
		order.verify(store).storePages(eq(id), argThat(pages -> pages.size() == 1
				&& pages.getFirst().source() == DocumentText.Source.text_layer));
	}

	@Test
	void sameBytesAgainIs409NamingTheStoredDocumentAndItsBatches() {
		givenUser(reviewerA);
		UUID existing = UUID.randomUUID();
		DocumentItem.BatchRef rejected = new DocumentItem.BatchRef(UUID.randomUUID(), ImportStatus.rejected);
		when(store.store(any())).thenReturn(Optional.empty());
		when(store.findIdBySha256(DocumentService.sha256(TEXT))).thenReturn(Optional.of(existing));
		when(store.find(existing)).thenReturn(Optional.of(new DocumentItem(existing, DocumentService.sha256(TEXT),
				TEXT.length, "text/plain", null, URL, NOW, null, NOW, DocumentText.Status.extracted, 1, 1, 0, List.of(rejected),
				true)));

		assertThatThrownBy(() -> service.upload(reviewerA.getId(), new DocumentService.Upload(TEXT, null, URL, null)))
				.isInstanceOf(DocumentAlreadyExistsException.class).hasMessageContaining(existing.toString());
		verify(store, never()).storePages(any(), any());
	}

	@Test
	void theLimitCantExceedWhatTheDatabaseAccepts() {
		assertThatThrownBy(() -> new DocumentService(new ReviewerAccess(userRepository), store, dataKind,
				transactionSettings, Clock.systemUTC(), DocumentService.DATABASE_MAX_BYTES + 1))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("regbridge.import.max-document-bytes");
	}

	@Test
	void sha256IsTheStandardHexDigest() {
		assertThat(DocumentService.sha256("abc".getBytes(StandardCharsets.US_ASCII)))
				.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

	private void givenUser(AppUser user) {
		when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
	}
}
