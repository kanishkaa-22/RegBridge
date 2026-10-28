package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.NotAllowedToReviewException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Real data b4: the AI service as maker of import batches (V14). It creates ai_suggested batches with notes for the
 * checker; a person always decides them; it never confirms, rejects or cancels, and the database refuses the same
 * things directly. Every test is ROLLED BACK; documents are synthetic and unique per test.
 */
@SpringBootTest
@WithPostgres
@Transactional
class AiImportDatabaseTest {

	private static final String URL = "https://regulator.example.invalid/reg-2025-03-ai";
	private static final String HYPHEN_NOTE = "line-end hyphen kept in \"com-municated\": check against the page";

	@Autowired
	private DocumentService documents;

	@Autowired
	private ImportService imports;

	@Autowired
	private ImportReadService reads;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private OwnerSql owner;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID aiService;
	private UUID regulation;

	@BeforeEach
	void setUp() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		aiService = userId("ai-service@regbridge.local");
		regulation = jdbc.queryForObject("select id from regulation where citation = 'SYN-IRA/REG/2025/03'", UUID.class);
	}

	@Test
	void theAiServiceProposesABatchWithNotesAndASingleReviewerCanConfirmIt() {
		UUID document = upload("proposal");

		ImportBatchDetail batch = imports.create(aiService, request(document,
				new CreateImportRequest.Item("Regulation 11(4)", "[FICTITIOUS] Reports shall be com-municated.", 3, null,
						null, null, "  " + HYPHEN_NOTE + " ")));

		assertThat(batch.origin()).isEqualTo("ai_suggested");
		assertThat(batch.createdBy().name()).isEqualTo("Synthetic AI service");
		assertThat(batch.items()).singleElement().satisfies(item -> {
			assertThat(item.origin()).isEqualTo("ai_suggested");
			assertThat(item.makerNote()).isEqualTo(HYPHEN_NOTE);
		});
		assertThat(reads.list(new ImportQueries.Filter(null, null, document), PageRequest.of(0, 5))
				.items()).singleElement().satisfies(row -> assertThat(row.origin()).isEqualTo("ai_suggested"));
		assertThat(jdbc.queryForObject("""
				select actor_id from audit_log where table_name = 'import_batch' and action = 'INSERT'
				  and row_pk = jsonb_build_object('id', ?::text)""", UUID.class, batch.id().toString())).isEqualTo(aiService);

		// the maker is the service account, so any reviewer is a different person: one reviewer can confirm
		ImportBatchDetail confirmed = imports.confirm(batch.id(), reviewerA, null,
				List.of(new ImportService.SignOff(batch.items().getFirst().id(), "Compared with page 3 in the test.")));
		assertThat(confirmed.status()).isEqualTo(ImportStatus.confirmed);
		assertThat(confirmed.reviewer().id()).isEqualTo(reviewerA);
	}

	@Test
	void aReviewersBatchStaysManual() {
		ImportBatchDetail batch = imports.create(reviewerA, request(upload("manual"), item("Regulation 11(4)")));
		assertThat(batch.origin()).isEqualTo("manual");
		assertThat(batch.items().getFirst().origin()).isEqualTo("manual");
		assertThat(batch.items().getFirst().makerNote()).isNull();
	}

	@Test
	void theAiServiceNeverConfirmsRejectsOrCancelsAndReviewersRejectRatherThanCancel() {
		UUID id = imports.create(aiService, request(upload("decide"), item("Regulation 11(4)"))).id();

		assertThatThrownBy(() -> imports.confirm(id, aiService, null)).isInstanceOf(NotAllowedToReviewException.class);
		assertThatThrownBy(() -> imports.reject(id, aiService, "no")).isInstanceOf(NotAllowedToReviewException.class);
		assertThatThrownBy(() -> imports.cancel(id, aiService, null)).isInstanceOf(NotAllowedToReviewException.class);
		assertThatThrownBy(() -> imports.cancel(id, reviewerA, null)).isInstanceOf(NotImportCreatorException.class)
				.hasMessageContaining("proposed by the AI service and can't be cancelled; reject it");

		assertThat(imports.reject(id, reviewerB, "Sections split wrongly.").status()).isEqualTo(ImportStatus.rejected);
	}

	@Test
	void theAiServiceCantClaimAnOcrCorrectionAndNotesAreChecked() {
		UUID document = upload("checks");
		assertThatThrownBy(() -> imports.create(aiService, request(document,
				new CreateImportRequest.Item("Regulation 11(4)", "[FICTITIOUS] x", null, null, null, true))))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("the AI service can't set it");
		for (String note : List.of(" ", "x".repeat(ImportService.MAX_MAKER_NOTE + 1))) {
			assertThatThrownBy(() -> imports.create(aiService, request(document,
					new CreateImportRequest.Item("Regulation 11(4)", "[FICTITIOUS] x", null, null, null, null, note))))
					.isInstanceOf(InvalidInputException.class).hasMessageContaining("'makerNote'");
		}
		assertThat(imports.create(aiService, request(document, new CreateImportRequest.Item("Regulation 11(4)",
				"[FICTITIOUS] x", null, null, null, null, "x".repeat(ImportService.MAX_MAKER_NOTE)))).items().getFirst()
				.makerNote()).hasSize(ImportService.MAX_MAKER_NOTE);
	}

	// ---------------- V14's safety nets (as the owner: the rule, not a permission) ----------------

	@Test
	void databaseRefusesTheServiceAccountAsChecker() {
		UUID id = imports.create(aiService, request(upload("checker"), item("Regulation 11(4)"))).id();
		UUID manual = imports.create(reviewerA, request(upload("checker 2"), item("Regulation 11(4)"),
				otherRegulation())).id();
		for (UUID batch : List.of(id, manual)) {
			assertThatThrownBy(() -> owner.update("""
					update import_batch set status = 'rejected', reviewer_id = ?, reviewed_at = now(), review_comment = 'x'
					where id = ?""", aiService, batch))
					.isInstanceOf(DataAccessException.class).rootCause()
					.hasMessageContaining("a service account can't be reviewer_id here");
		}
	}

	@Test
	void databaseKeepsOriginAndMakerTogether() {
		UUID document = upload("origin");
		assertThatThrownBy(() -> insertBatch(document, aiService, "manual"))
				.isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("origin ai_suggested if and only if a service account creates it");
		assertThatThrownBy(() -> insertBatch(document, reviewerA, "ai_suggested"))
				.isInstanceOf(DataAccessException.class).rootCause()
				.hasMessageContaining("origin ai_suggested if and only if a service account creates it");
	}

	@Test
	void databaseGivesAnItemItsBatchsOriginAndRefusesAnEmptyNote() {
		UUID id = imports.create(aiService, request(upload("item origin"), item("Regulation 11(4)"))).id();
		assertThatThrownBy(() -> insertItem(id, "manual", null))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("an item has its batch's origin");
		assertThatThrownBy(() -> insertItem(id, "ai_suggested", " "))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("import_item_maker_note_check");
		assertThat(insertItem(id, "ai_suggested", "a note")).isEqualTo(1);
		assertThatThrownBy(() -> owner.update("update import_item set maker_note = 'changed' where batch_id = ?", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("fixed after insert");
		assertThatThrownBy(() -> owner.update("update import_batch set origin = 'manual' where id = ?", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("only the decision can change");
	}

	// ---------------- helpers ----------------

	private CreateImportRequest request(UUID document, CreateImportRequest.Item item) {
		return request(document, item, regulation);
	}

	private static CreateImportRequest request(UUID document, CreateImportRequest.Item item, UUID regulationId) {
		return new CreateImportRequest(document, regulationId, null, List.of(item), null);
	}

	private static CreateImportRequest.Item item(String section) {
		return new CreateImportRequest.Item(section, "[FICTITIOUS] text", null, null, null);
	}

	/** A second seeded regulation (one pending batch per regulation). */
	private UUID otherRegulation() {
		return jdbc.queryForObject("select id from regulation where is_synthetic and id <> ? order by citation limit 1",
				UUID.class, regulation);
	}

	private int insertBatch(UUID document, UUID createdBy, String origin) {
		return owner.update("""
				insert into import_batch (document_id, is_new_regulation, regulation_id, created_by, origin, is_synthetic)
				values (?, false, ?, ?, ?, true)""", document, otherRegulation(), createdBy, origin);
	}

	private int insertItem(UUID batch, String origin, String note) {
		return owner.update("""
				insert into import_item (batch_id, position, section, verbatim_text, action, origin, maker_note, is_synthetic)
				values (?, 99, 'Regulation 99(1)', '[FICTITIOUS] x', 'new', ?, ?, true)""", batch, origin, note);
	}

	private UUID upload(String label) {
		byte[] bytes = ("[FICTITIOUS TEXT FOR TESTING] " + label + " " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
		return documents.upload(reviewerA, new DocumentService.Upload(bytes, "ai.txt", URL, null)).id();
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
