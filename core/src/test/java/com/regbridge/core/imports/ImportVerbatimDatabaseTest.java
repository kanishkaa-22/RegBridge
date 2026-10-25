package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.imports.DocumentTextTest.TestPage;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The verbatim check end to end on the seeded test container (V11, V12): items are checked against the document's
 * extracted pages when the batch is created, and a batch is confirmed only when the checker has signed off every item
 * the check could not confirm. Test PDFs come from DocumentTextTest; every row rolls back.
 */
@SpringBootTest
@WithPostgres
@Transactional
class ImportVerbatimDatabaseTest {

	private static final String URL = "https://regulator.example.invalid/verbatim-test";
	private static final String RIGHT = "[FICTITIOUS] The insurer shall reply to every complaint within 14 days.";

	@Autowired
	private DocumentService documents;

	@Autowired
	private ImportService imports;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID regulation;

	@BeforeEach
	void seed() {
		reviewerA = jdbc.queryForObject("select id from app_user where email = 'reviewer.a@regbridge.local'", UUID.class);
		reviewerB = jdbc.queryForObject("select id from app_user where email = 'reviewer.b@regbridge.local'", UUID.class);
		regulation = jdbc.queryForObject("select id from regulation where citation = 'SYN-IRA/REG/2025/03'", UUID.class);
	}

	@Test
	void itemsAreCheckedAgainstTheDocumentsPagesWhenTheBatchIsCreated() {
		ImportBatchDetail batch = batchOnTwoPagePdf();

		assertThat(batch.document().textExtraction()).isEqualTo(DocumentText.Status.extracted);
		assertThat(batch.document().pageCount()).isEqualTo(2);
		ImportBatchDetail.Item found = batch.items().getFirst();
		assertThat(found.page()).as("the page the text is on, though the maker gave none").isEqualTo(2);
		assertThat(found.verbatim()).isEqualTo(new ImportBatchDetail.Verbatim(VerbatimCheck.Status.found, 2, false, null, null));
		ImportBatchDetail.Item changed = batch.items().get(1);
		assertThat(changed.verbatim().status()).isEqualTo(VerbatimCheck.Status.not_found);
		assertThat(changed.page()).as("never a guess: the closest page is only in the note").isNull();
		assertThat(changed.verbatim().note()).contains("match page 2").contains("the item says \"15 days.\"")
				.contains("the document says \"14 days.\"");
		assertThat(changed.verbatim().signOff()).isNull();
	}

	@Test
	void theCheckerMustSignOffWhatTheCheckCouldNotConfirmThenItIsRecordedWithTheRequirement() {
		ImportBatchDetail batch = batchOnTwoPagePdf();
		UUID changed = batch.items().get(1).id();

		assertThatThrownBy(() -> imports.confirm(batch.id(), reviewerB, null))
				.isInstanceOf(VerbatimSignOffMissingException.class).hasMessageContaining("Regulation 11(5)");

		ImportBatchDetail confirmed = imports.confirm(batch.id(), reviewerB, null,
				List.of(new ImportService.SignOff(changed, "Page 2 says 14 days; the amendment's printed text says 15.")));

		assertThat(confirmed.status()).isEqualTo(ImportStatus.confirmed);
		ImportBatchDetail.SignOff signOff = confirmed.items().get(1).verbatim().signOff();
		assertThat(signOff.reason()).isEqualTo("Page 2 says 14 days; the amendment's printed text says 15.");
		assertThat(signOff.by().id()).isEqualTo(reviewerB);
		assertThat(jdbc.queryForObject("select url from requirement where import_batch_id = ? and section = 'Regulation 11(4)'",
				String.class, batch.id())).isEqualTo(URL + "#page=2");
	}

	@Test
	void aDocumentThatForbidsExtractingLeavesEveryItemNotCheckedToBeComparedByEye() {
		DocumentItem document = documents.upload(reviewerA, new DocumentService.Upload(DocumentTextTest.pdf(
				DocumentTextTest.protection("", false, true), new TestPage(false, RIGHT, UUID.randomUUID().toString())),
				"restricted.pdf", URL, null));
		ImportBatchDetail batch = create(document.id(), "Regulation 11(4)", RIGHT);
		assertThat(batch.document().textExtraction()).isEqualTo(DocumentText.Status.not_permitted);
		assertThat(batch.items().getFirst().verbatim().status()).isEqualTo(VerbatimCheck.Status.not_checked);
		assertThat(batch.items().getFirst().verbatim().note()).contains("by eye");
	}

	@Test
	void databaseRefusesSignOffsThatDontBelongAndConfirmingWithoutThem() {
		ImportBatchDetail batch = batchOnTwoPagePdf();
		UUID found = batch.items().getFirst().id();
		UUID changed = batch.items().get(1).id();
		String insert = "insert into import_item_check (item_id, reason, checked_by, is_synthetic) values (?, 'x', ?, true)";

		assertThatThrownBy(() -> owner.update(insert, found, reviewerB))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("needs no sign-off");
		assertThatThrownBy(() -> owner.update(insert, changed, reviewerA))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("the maker of batch");
		assertThatThrownBy(() -> owner.update(
				"update import_batch set status = 'confirmed', reviewer_id = ?, reviewed_at = now() where id = ?",
				reviewerB, batch.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("has not signed them off");

		owner.update(insert, changed, reviewerB);
		assertThatThrownBy(() -> owner.update("update import_item_check set reason = 'y' where item_id = ?", changed))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is final");
		assertThatThrownBy(() -> owner.update("update import_item set verbatim_status = 'found' where id = ?", changed))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("fixed after insert");
	}

	@Test
	void textCorrectedFromOcrRecordsWhoCorrectedItAndOnlyWhereTheDocumentHasOcrPages() {
		// a scanned page whose OCR layer misread "III" as "111"; the maker typed it as printed and says so
		byte[] scan = DocumentTextTest.pdf(new TestPage(true, "[FICTITIOUS] CHAPTER 111 PROPOSAL " + UUID.randomUUID()));
		DocumentItem document = documents.upload(reviewerA, new DocumentService.Upload(scan, "scan.pdf", URL, null));
		ImportBatchDetail batch = imports.create(reviewerA, new CreateImportRequest(document.id(), regulation, null, List.of(
				new CreateImportRequest.Item("Regulation 11(4)", "[FICTITIOUS] CHAPTER III PROPOSAL", null, null, null, true)),
				List.of()));

		ImportBatchDetail.Item item = batch.items().getFirst();
		assertThat(item.correctedFromOcrBy().id()).isEqualTo(reviewerA);
		assertThat(item.verbatim().status()).isEqualTo(VerbatimCheck.Status.not_found);
		assertThat(item.verbatim().ocr()).isTrue();
		assertThat(item.verbatim().note()).contains("OCR").contains("page image");

		// a born-digital document has nothing to correct from OCR
		DocumentItem digital = documents.upload(reviewerA, new DocumentService.Upload(DocumentTextTest.pdf(
				new TestPage(false, RIGHT, UUID.randomUUID().toString())), "digital.pdf", URL, null));
		assertThatThrownBy(() -> imports.create(reviewerA, new CreateImportRequest(digital.id(), regulation, null,
				List.of(new CreateImportRequest.Item("Regulation 11(4)", RIGHT, null, null, null, true)), List.of())))
				.isInstanceOf(com.regbridge.core.common.web.InvalidInputException.class)
				.hasMessageContaining("only for a document with OCR pages");
	}

	@Test
	void databaseRecordsACorrectionFromOcrOnlyForTheMakerOnADocumentWithOcrPages() {
		ImportBatchDetail batch = batchOnTwoPagePdf();   // born-digital: no OCR pages
		String insert = "insert into import_item (batch_id, position, section, verbatim_text, action, is_synthetic, "
				+ "corrected_from_ocr, corrected_by) values (?, 9, 'Regulation 11(9)', 'x', 'new', true, true, ?)";
		assertThatThrownBy(() -> owner.update(insert, batch.id(), reviewerB))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("the batch's maker");
		assertThatThrownBy(() -> owner.update(insert, batch.id(), reviewerA))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("no OCR pages to correct");
		assertThatThrownBy(() -> owner.update("insert into import_item (batch_id, position, section, verbatim_text, action, "
				+ "is_synthetic, corrected_from_ocr) values (?, 9, 'Regulation 11(9)', 'x', 'new', true, true)", batch.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("import_item_ocr_correction");
	}

	/** Reviewer A's batch on a two-page PDF: 11(4) as printed on page 2, 11(5) with one figure changed. */
	private ImportBatchDetail batchOnTwoPagePdf() {
		byte[] pdf = DocumentTextTest.pdf(new TestPage(false, "[FICTITIOUS] Amendment " + UUID.randomUUID()),
				new TestPage(false, "[FICTITIOUS] The insurer shall reply to every complaint within", "14 days."));
		DocumentItem document = documents.upload(reviewerA, new DocumentService.Upload(pdf, "amendment.pdf", URL, null));
		return imports.create(reviewerA, new CreateImportRequest(document.id(), regulation, null, List.of(
				new CreateImportRequest.Item("Regulation 11(4)", RIGHT, null, null, null),
				new CreateImportRequest.Item("Regulation 11(5)", RIGHT.replace("14 days", "15 days"), null, null, null)),
				List.of()));
	}

	private ImportBatchDetail create(UUID documentId, String section, String text) {
		return imports.create(reviewerA, new CreateImportRequest(documentId, regulation, null,
				List.of(new CreateImportRequest.Item(section, text, null, null, null)), List.of()));
	}
}
