package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.imports.DocumentTextTest.TestPage;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * A document's text, page by page, on the seeded test container (V11): stored with the document at upload, reported
 * in its metadata, left out of the audit log, never changed; a PDF that forbids extracting keeps only its page count.
 * Test PDFs are made by DocumentTextTest; every row here rolls back.
 */
@SpringBootTest
@WithPostgres
@Transactional
class DocumentPagesDatabaseTest {

	private static final String URL = "https://regulator.example.invalid/pages-test";

	@Autowired
	private DocumentService documents;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID reviewerA;

	@BeforeEach
	void seedUser() {
		reviewerA = jdbc.queryForObject("select id from app_user where email = 'reviewer.a@regbridge.local'", UUID.class);
	}

	@Test
	void aPdfsPagesAreStoredWithItAndCountedByWhereTheirTextCameFrom() {
		DocumentItem item = upload(DocumentTextTest.pdf(new TestPage(false, "12.3. The decision " + UUID.randomUUID()),
				new TestPage(true, "CHAPTER 111"), new TestPage(false)));

		assertThat(item.textExtraction()).isEqualTo(DocumentText.Status.extracted);
		assertThat(item.pageCount()).isEqualTo(3);
		assertThat(item.textLayerPages()).isEqualTo(1);
		assertThat(item.ocrPages()).isEqualTo(1);
		List<Map<String, Object>> pages = jdbc.queryForList(
				"select page_number, text_source, content from document_page where document_id = ? order by page_number",
				item.id());
		assertThat(pages).extracting(row -> row.get("text_source")).containsExactly("text_layer", "ocr_layer", "none");
		assertThat((String) pages.getFirst().get("content")).startsWith("12.3. The decision ");
	}

	@Test
	void pageTextNeverReachesTheAuditLogButEachPageIsAudited() {
		DocumentItem item = upload(DocumentTextTest.pdf(new TestPage(false, "Confidential page text " + UUID.randomUUID())));
		List<String> audited = jdbc.queryForList(
				"select new_data::text from audit_log where table_name = 'document_page' and row_pk ->> 'document_id' = ?",
				String.class, item.id().toString());
		assertThat(audited).hasSize(1);
		assertThat(audited.getFirst()).contains("\"page_number\": 1").contains("text_layer")
				.doesNotContain("Confidential page text").doesNotContain("\"content\"");
	}

	@Test
	void aPdfThatForbidsExtractingKeepsItsPageCountAndNoText() {
		DocumentItem item = upload(DocumentTextTest.pdf(DocumentTextTest.protection("", false, true),
				new TestPage(false, "Clause " + UUID.randomUUID()), new TestPage(false, "2")));

		assertThat(item.textExtraction()).isEqualTo(DocumentText.Status.not_permitted);
		assertThat(item.pageCount()).isEqualTo(2);
		assertThat(item.textLayerPages() + item.ocrPages()).isZero();
		assertThat(jdbc.queryForObject("select count(*) from document_page where document_id = ?", Long.class, item.id()))
				.isZero();
		// still viewable: printing is allowed
		assertThat(documents.pageImage(item.id(), 2)).startsWith(0x89, 'P', 'N', 'G');
	}

	@Test
	void databaseRefusesChangingAPageOrAddingOneThatDoesntBelong() {
		DocumentItem item = upload(DocumentTextTest.pdf(new TestPage(false, "Page " + UUID.randomUUID())));
		assertThatThrownBy(() -> owner.update(
				"update document_page set content = 'altered' where document_id = ?", item.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is immutable");
		assertThatThrownBy(() -> owner.update("insert into document_page (document_id, page_number, text_source, content) "
				+ "values (?, 2, 'text_layer', 'x')", item.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is beyond document");

		DocumentItem restricted = upload(DocumentTextTest.pdf(DocumentTextTest.protection("", false, true),
				new TestPage(false, "Clause " + UUID.randomUUID())));
		assertThatThrownBy(() -> owner.update("insert into document_page (document_id, page_number, text_source, content) "
				+ "values (?, 1, 'text_layer', 'x')", restricted.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("has no extracted text");
		assertThatThrownBy(() -> owner.update("insert into document_page (document_id, page_number, text_source, content) "
				+ "values (?, 1, 'none', 'x')", item.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("document_page_text");
	}

	@Test
	void aSyntheticDocumentsPagesGoWithIt() {
		DocumentItem item = upload(DocumentTextTest.pdf(new TestPage(false, "Removable " + UUID.randomUUID())));
		owner.update("delete from source_document where id = ?", item.id());
		assertThat(jdbc.queryForObject("select count(*) from document_page where document_id = ?", Long.class, item.id()))
				.isZero();
	}

	@Test
	void pagesAreListedInOrderWithinARangeAndCostAFixedNumberOfStatements() {
		DocumentItem item = upload(DocumentTextTest.pdf(new TestPage(false, "One " + UUID.randomUUID()),
				new TestPage(true, "Two"), new TestPage(false), new TestPage(false, "Four")));

		var all = documents.pages(item.id(), null, null, org.springframework.data.domain.PageRequest.of(0, 20));
		assertThat(all.items()).extracting(DocumentPageItem::pageNumber).containsExactly(1, 2, 3, 4);
		assertThat(all.items()).extracting(DocumentPageItem::textSource).containsExactly(DocumentText.Source.text_layer,
				DocumentText.Source.ocr_layer, DocumentText.Source.none, DocumentText.Source.text_layer);
		assertThat(all.items().get(1).text()).isEqualTo("Two");
		assertThat(all.items()).allMatch(DocumentPageItem::synthetic);
		assertThat(all.sort()).containsExactly("pageNumber,asc", "id,asc");   // the id tiebreaker, as on every list

		var range = documents.pages(item.id(), 2, 3, org.springframework.data.domain.PageRequest.of(0, 1));
		assertThat(range.items()).extracting(DocumentPageItem::pageNumber).containsExactly(2);
		assertThat(range.totalItems()).isEqualTo(2);

		StatementCounter counter = new StatementCounter(entityManagerFactory);
		assertThat(counter.count(() -> documents.pages(item.id(), null, null,
				org.springframework.data.domain.PageRequest.of(0, 20))).statements()).isEqualTo(2);
		assertThat(counter.count(() -> documents.pages(item.id(), 1, 4,
				org.springframework.data.domain.PageRequest.of(0, 2))).statements()).isEqualTo(3);
	}

	@Test
	void anUnknownDocumentIs404AndARangeThatEndsBeforeItStartsIs400() {
		assertThatThrownBy(() -> documents.pages(UUID.randomUUID(), null, null,
				org.springframework.data.domain.PageRequest.of(0, 20)))
				.isInstanceOf(com.regbridge.core.common.web.ResourceNotFoundException.class);
		assertThatThrownBy(() -> documents.pages(UUID.randomUUID(), 5, 2, org.springframework.data.domain.PageRequest.of(0, 20)))
				.isInstanceOf(com.regbridge.core.common.web.InvalidInputException.class).hasMessageContaining("before 'from'");
	}

	private DocumentItem upload(byte[] pdf) {
		return documents.upload(reviewerA, new DocumentService.Upload(pdf, "test.pdf", URL, null));
	}
}
