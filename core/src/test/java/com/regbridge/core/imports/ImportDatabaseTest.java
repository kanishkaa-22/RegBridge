package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.coverage.CoverageService;
import com.regbridge.core.coverage.CoverageSummary;
import com.regbridge.core.impact.ImpactItem;
import com.regbridge.core.impact.ImpactService;
import com.regbridge.core.impact.ImpactType;
import com.regbridge.core.mapping.CommentRequiredException;
import com.regbridge.core.mapping.SyntheticRealMixException;
import com.regbridge.core.testsupport.StatementCounter;
import com.regbridge.core.testsupport.StatementCounter.Counted;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import com.regbridge.core.user.NotAllowedToReviewException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regulation import end to end on the seeded test container: documents, staged batches, maker-checker,
 * confirmation writing requirements, coverage and change impact, the data-kind guard and V7's safety nets.
 * Every test is ROLLED BACK; documents are synthetic and unique per test (their text contains a random id).
 */
@SpringBootTest
@WithPostgres
@Transactional
class ImportDatabaseTest {

	private static final String URL = "https://regulator.example.invalid/reg-2025-03-amendment";
	private static final LocalDate TODAY = LocalDate.of(2026, 10, 13);

	@Autowired
	private DocumentService documents;

	@Autowired
	private ImportService imports;

	@Autowired
	private ImportReadService reads;

	@Autowired
	private DataKind dataKind;

	@Autowired
	private CoverageService coverage;

	@Autowired
	private ImpactService impacts;

	@Autowired
	private JdbcTemplate jdbc;

	/** Safety nets run as the schema owner: they test the trigger or constraint, not a permission. */
	@Autowired
	private OwnerSql owner;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID regulation;
	private Map<String, Object> r111;   // current Regulation 11(1)
	private Map<String, Object> r113;   // current Regulation 11(3)

	@BeforeEach
	void setUp() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		regulation = jdbc.queryForObject("select id from regulation where citation = 'SYN-IRA/REG/2025/03'", UUID.class);
		r111 = current("Regulation 11(1)");
		r113 = current("Regulation 11(3)");
	}

	// ---------------- documents ----------------

	@Test
	void uploadStoresTheBytesWithAHashTheDatabaseVerifiesAndKeepsThemOutOfTheAuditLog() {
		byte[] bytes = text("upload");

		DocumentItem stored = documents.upload(reviewerA, new DocumentService.Upload(bytes, "C:\\docs\\amend.txt", URL, null));

		assertThat(stored.sha256()).isEqualTo(DocumentService.sha256(bytes)).isEqualTo(jdbc.queryForObject(
				"select encode(sha256(content), 'hex') from source_document where id = ?", String.class, stored.id()));
		assertThat(stored.contentType()).isEqualTo("text/plain");
		assertThat(stored.fileName()).isEqualTo("amend.txt");   // no client path
		assertThat(stored.synthetic()).isTrue();                // regbridge.data_kind not set = synthetic
		assertThat(stored.uploadedBy().name()).isEqualTo("Synthetic Reviewer A");
		assertThat(documents.content(stored.id()).bytes()).isEqualTo(bytes);
		assertThat(jdbc.queryForObject("""
				select jsonb_exists(new_data, 'content') from audit_log where table_name = 'source_document'
				  and row_pk = jsonb_build_object('id', ?::text)""", Boolean.class, stored.id().toString())).isFalse();

		assertThatThrownBy(() -> documents.upload(reviewerB, new DocumentService.Upload(bytes, "again.txt", URL, null)))
				.isInstanceOf(DocumentAlreadyExistsException.class).hasMessageContaining(stored.id().toString());
		byte[] pdf = ("%PDF-1.4\n% [FICTITIOUS] " + UUID.randomUUID() + "\n%%EOF").getBytes(StandardCharsets.US_ASCII);
		assertThat(documents.upload(reviewerA, new DocumentService.Upload(pdf, "a.pdf", URL, null)).contentType())
				.isEqualTo("application/pdf");
	}

	// ---------------- a new version of an existing regulation ----------------

	@Test
	void newVersionIsStagedUntilAnotherReviewerConfirmsThenSupersedesAndAddsSections() {
		UUID approvedOnOldWording = approvedMapping(r111, "CGL-G02");   // own data: becomes a change-impact item
		CoverageSummary before = coverage.summary(TODAY, null, null);
		long products = jdbc.queryForObject("select count(*) from product where is_synthetic", Long.class);
		DocumentItem document = upload("new version");

		ImportBatchDetail batch = imports.create(reviewerA, new CreateImportRequest(document.id(), regulation, null, List.of(
				item("Regulation 11(1)", "[FICTITIOUS TEXT FOR TESTING] The insurer shall acknowledge every grievance within two days."),
				item("regulation  11(3)", "  " + ((String) r113.get("verbatim_text")).replace(" within ", "\n  within ") + " "),
				item("Regulation 11(4)", "[FICTITIOUS TEXT FOR TESTING] The insurer shall publish its grievance statistics every quarter.")),
				null));

		assertThat(batch.status()).isEqualTo(ImportStatus.pending);
		assertThat(batch.kind()).isEqualTo("new_version");
		assertThat(batch.counts()).isEqualTo(new ImportBatchDetail.Counts(1, 1, 1, 0));
		assertThat(batch.items()).extracting(ImportBatchDetail.Item::action).containsExactly(
				ImportItemAction.changed, ImportItemAction.unchanged, ImportItemAction.new_);
		ImportBatchDetail.Item changed = batch.items().getFirst();
		assertThat(changed.matchedRequirement().requirementId()).isEqualTo(r111.get("id"));
		assertThat(changed.diff()).anySatisfy(s -> assertThat(s.text()).isEqualTo("two"));
		// unchanged and new items have no diff: an empty list, never null (the API's lists are never null)
		assertThat(batch.items().get(1).diff()).isNotNull().isEmpty();
		assertThat(batch.items().get(2).diff()).isNotNull().isEmpty();
		assertThat(changed.impactPreview().approvedMappings()).isPositive();
		assertThat(batch.items().get(1).section()).isEqualTo("regulation 11(3)");   // whitespace collapsed, wording kept
		assertThat(batch.newCoverageCells()).isEqualTo(products);
		assertThat(batch.notInBatch()).extracting(ImportBatchDetail.SectionRef::section)
				.doesNotContain("Regulation 11(1)", "Regulation 11(3)").contains("Regulation 14(2)");

		// staged: nothing outside the batch changed
		assertThat(coverage.summary(TODAY, null, null).cells()).isEqualTo(before.cells());
		assertThat(jdbc.queryForObject("select is_current from requirement where id = ?", Boolean.class, r111.get("id"))).isTrue();
		assertThatThrownBy(() -> imports.confirm(batch.id(), reviewerA, null)).isInstanceOf(ImportMakerCheckerException.class);

		ImportBatchDetail confirmed = confirmSigningOff(batch.id(), reviewerB, "Checked against the document.");

		assertThat(confirmed.status()).isEqualTo(ImportStatus.confirmed);
		assertThat(confirmed.reviewer().name()).isEqualTo("Synthetic Reviewer B");
		assertThat(confirmed.snapshotId()).isNotNull();
		assertThat(jdbc.queryForObject("select document_id from source_snapshot where id = ?", UUID.class,
				confirmed.snapshotId())).isEqualTo(document.id());
		assertThat(jdbc.queryForObject("select is_current from requirement where id = ?", Boolean.class, r111.get("id"))).isFalse();
		UUID new111 = confirmed.items().getFirst().createdRequirementId();
		assertThat(jdbc.queryForMap("select supersedes_id, is_current, import_batch_id, url from requirement where id = ?", new111))
				.containsEntry("supersedes_id", r111.get("id")).containsEntry("is_current", true)
				.containsEntry("import_batch_id", batch.id()).containsEntry("url", document.sourceUrl());
		assertThat(confirmed.items().get(1).createdRequirementId()).isNull();   // unchanged: the old row stays current
		assertThat(jdbc.queryForObject("select is_current from requirement where id = ?", Boolean.class, r113.get("id"))).isTrue();
		assertThat(jdbc.queryForObject("select section from requirement where id = ?", String.class,
				confirmed.items().get(2).createdRequirementId())).isEqualTo("Regulation 11(4)");
		assertThat(coverage.summary(TODAY, null, null).cells().total()).isEqualTo(before.cells().total() + products);
		assertThat(jdbc.queryForList("""
				select distinct actor_id from audit_log where table_name = 'requirement' and action = 'INSERT'
				  and new_data ->> 'import_batch_id' = ?""", UUID.class, batch.id().toString())).containsExactly(reviewerB);
		PageResponse<ImpactItem> wordingItems = impacts.list(null, null, ImpactType.requirement_superseded, null, null,
				PageRequest.of(0, 100));
		assertThat(wordingItems.items()).anySatisfy(i -> {
			assertThat(i.source().id()).isEqualTo(approvedOnOldWording);
			assertThat(i.target().requirement().id()).isEqualTo(new111);
		});
		assertThat(reads.history(batch.id()).events()).extracting(e -> e.summary()).containsExactly(
				"Import proposed by Synthetic Reviewer A.",
				"Confirmed by Synthetic Reviewer B with comment “Checked against the document.”");
	}

	@Test
	void renumberingAndRetiringAreExplicitAndConfirmedWithoutSuccessorsWhereRetired() {
		DocumentItem document = upload("renumber");
		UUID r145 = (UUID) current("Regulation 14(5)").get("id");

		ImportBatchDetail batch = imports.create(reviewerA, new CreateImportRequest(document.id(), regulation, null, List.of(
				new CreateImportRequest.Item("Regulation 11(5)", (String) r113.get("verbatim_text"), 9, (UUID) r113.get("id"), null)),
				List.of("Regulation 14(5)")));

		assertThat(batch.items()).extracting(ImportBatchDetail.Item::action)
				.containsExactly(ImportItemAction.changed, ImportItemAction.retire);   // renumbered: a new row even with the same text
		confirmSigningOff(batch.id(), reviewerB, null);

		assertThat(jdbc.queryForMap("select section, supersedes_id from requirement where id = (select created_requirement_id "
				+ "from import_item where batch_id = ? and position = 1)", batch.id()))
				.containsEntry("section", "Regulation 11(5)").containsEntry("supersedes_id", r113.get("id"));
		assertThat(jdbc.queryForObject("select is_current from requirement where id = ?", Boolean.class, r145)).isFalse();
		assertThat(jdbc.queryForObject("select count(*) from requirement where supersedes_id = ?", Integer.class, r145)).isZero();
	}

	@Test
	void matchesThatCantWorkAre422AndBadItemsAre400() {
		UUID document = upload("bad items").id();
		UUID otherRegulationsRequirement = jdbc.queryForObject(
				"select id from requirement where is_current and regulation_id <> ? limit 1", UUID.class, regulation);

		assertThatThrownBy(() -> create(document, new CreateImportRequest.Item("Regulation 11(1)", "x", null, null, true)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("is already current");
		assertThatThrownBy(() -> create(document, new CreateImportRequest.Item("Regulation 99(9)", "x", null,
				otherRegulationsRequirement, null)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("not a current requirement of this regulation");
		assertThatThrownBy(() -> imports.create(reviewerA, new CreateImportRequest(document, regulation, null, List.of(),
				List.of("Regulation 99(9)"))))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("to retire");
		assertThatThrownBy(() -> imports.create(reviewerA, new CreateImportRequest(document, regulation, null,
				List.of(item("Regulation 11(4)", "a"), item("regulation 11(4) ", "b")), null)))
				.isInstanceOf(com.regbridge.core.common.web.InvalidInputException.class).hasMessageContaining("more than once");
	}

	// ---------------- a new regulation ----------------

	@Test
	void newRegulationIsCreatedOnlyAtConfirmation() {
		String citation = "SYN-IRA/CIR/TEST/" + UUID.randomUUID().toString().substring(0, 8);
		DocumentItem document = upload("new regulation");
		CreateImportRequest.NewRegulation metadata = new CreateImportRequest.NewRegulation("syn-ira", citation,
				"[FICTITIOUS] Test circular", "circular", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 1),
				"https://regulator.example.invalid/test-circular");

		ImportBatchDetail batch = imports.create(reviewerA, new CreateImportRequest(document.id(), null, metadata, List.of(
				item("Para 1", "[FICTITIOUS TEXT FOR TESTING] First test requirement."),
				item("Para 2", "[FICTITIOUS TEXT FOR TESTING] Second test requirement.")), null));

		assertThat(batch.kind()).isEqualTo("new_regulation");
		assertThat(batch.regulation()).isNull();
		assertThat(batch.newRegulation().regulatorCode()).isEqualTo("SYN-IRA");
		assertThat(batch.notInBatch()).isEmpty();
		assertThat(jdbc.queryForObject("select count(*) from regulation where citation = ?", Integer.class, citation)).isZero();
		assertThatThrownBy(() -> imports.create(reviewerB, new CreateImportRequest(upload("same citation").id(), null,
				metadata, List.of(item("Para 1", "x")), null))).isInstanceOf(ImportPendingExistsException.class);

		ImportBatchDetail confirmed = confirmSigningOff(batch.id(), reviewerB, null);

		assertThat(confirmed.regulation().citation()).isEqualTo(citation);
		assertThat(jdbc.queryForObject("select count(*) from requirement where regulation_id = ? and is_current", Integer.class,
				confirmed.regulation().id())).isEqualTo(2);
		assertThatThrownBy(() -> imports.create(reviewerA, new CreateImportRequest(upload("again").id(), null, metadata,
				List.of(item("Para 1", "x")), null))).isInstanceOf(RegulationAlreadyExistsException.class);
	}

	// ---------------- lifecycle rules ----------------

	@Test
	void onePendingBatchPerRegulationCancelByTheMakerRejectWithAReasonAndEachDocumentImportedOnce() {
		DocumentItem first = upload("first");
		DocumentItem second = upload("second");
		ImportBatchDetail pending = create(first.id(), item("Regulation 11(4)", "[FICTITIOUS] New section."));

		assertThatThrownBy(() -> create(second.id(), item("Regulation 11(4)", "x")))
				.isInstanceOf(ImportPendingExistsException.class).hasMessageContaining(pending.id().toString());
		assertThatThrownBy(() -> imports.cancel(pending.id(), reviewerB, null)).isInstanceOf(NotImportCreatorException.class);
		assertThat(imports.cancel(pending.id(), reviewerA, "Wrong section number.").status()).isEqualTo(ImportStatus.cancelled);
		assertThatThrownBy(() -> imports.confirm(pending.id(), reviewerB, null)).isInstanceOf(ImportAlreadyDecidedException.class);

		ImportBatchDetail retry = create(first.id(), item("Regulation 11(4)", "[FICTITIOUS] New section."));   // same document again
		assertThatThrownBy(() -> imports.reject(retry.id(), reviewerB, " ")).isInstanceOf(CommentRequiredException.class);
		assertThat(imports.reject(retry.id(), reviewerB, "Text doesn't match page 8.").status()).isEqualTo(ImportStatus.rejected);
		ImportBatchDetail third = create(first.id(), item("Regulation 11(4)", "[FICTITIOUS] New section."));
		confirmSigningOff(third.id(), reviewerB, null);

		assertThatThrownBy(() -> create(first.id(), item("Regulation 11(5)", "x")))
				.isInstanceOf(DocumentAlreadyImportedException.class).hasMessageContaining(third.id().toString());
		// one transaction here, so the three batches share created_at: compare without order
		assertThat(documents.get(first.id()).batches()).extracting(DocumentItem.BatchRef::status)
				.containsExactlyInAnyOrder(ImportStatus.cancelled, ImportStatus.rejected, ImportStatus.confirmed);
	}

	@Test
	void batchThatNoLongerMatchesTheRegulationCantBeConfirmed() {
		ImportBatchDetail batch = create(upload("stale").id(), item("Regulation 11(1)", "[FICTITIOUS] Acknowledge in two days."));
		// meanwhile 11(1) got new wording another way (simulated, rolled back)
		entityManager.flush();
		jdbc.update("update requirement set is_current = false where id = ?", r111.get("id"));
		jdbc.update("""
				insert into requirement (regulation_id, section, verbatim_text, source, url, retrieval_date, supersedes_id, is_synthetic)
				select regulation_id, section, verbatim_text || ' (amended)', source, url, now(), id, true
				from requirement where id = ?""", r111.get("id"));
		entityManager.clear();

		assertThatThrownBy(() -> imports.confirm(batch.id(), reviewerB, null))
				.isInstanceOf(ImportStaleException.class).hasMessageContaining("Regulation 11(1)");
	}

	// ---------------- real vs synthetic ----------------

	@Test
	void theDatabaseSettingDecidesWhetherDocumentsAreRealAndRealNeverMixesWithSynthetic() {
		assertThat(dataKind.real()).isFalse();
		jdbc.queryForObject("select set_config('regbridge.data_kind', 'real', true)", String.class);
		assertThat(dataKind.real()).isTrue();

		assertThatThrownBy(() -> documents.upload(reviewerA, new DocumentService.Upload(text("real by synthetic"), "a.txt", URL, null)))
				.isInstanceOf(NotAllowedToReviewException.class);
		UUID realReviewer = jdbc.queryForObject("""
				insert into app_user (email, display_name, role, is_synthetic) values (?, 'Test Real Reviewer', 'reviewer', false)
				returning id""", UUID.class, "real." + UUID.randomUUID() + "@test.invalid");
		DocumentItem real = documents.upload(realReviewer, new DocumentService.Upload(text("real"), "a.txt", URL, null));

		assertThat(real.synthetic()).isFalse();
		assertThatThrownBy(() -> imports.create(realReviewer, new CreateImportRequest(real.id(), regulation, null,
				List.of(item("Regulation 11(4)", "x")), null))).isInstanceOf(SyntheticRealMixException.class);
	}

	// ---------------- reads ----------------

	@Test
	void detailIsThreeStatementsListOneOrTwoDocumentOne() {
		ImportBatchDetail first = create(upload("count 1").id(), item("Regulation 11(4)", "[FICTITIOUS] a"));
		ImportBatchDetail second = imports.create(reviewerA, new CreateImportRequest(upload("count 2").id(), null,
				new CreateImportRequest.NewRegulation("SYN-IRA", "SYN-IRA/CIR/COUNT/" + UUID.randomUUID(), "[FICTITIOUS] Count",
						null, null, null, "https://regulator.example.invalid/count"), List.of(item("Para 1", "x")), null));
		entityManager.flush();
		entityManager.clear();
		StatementCounter counter = new StatementCounter(entityManagerFactory);

		Counted<ImportBatchDetail> detail = counter.count(() -> reads.get(first.id()));
		Counted<Object> unknown = counter.count(() -> {
			assertThatThrownBy(() -> reads.get(UUID.randomUUID())).hasMessageStartingWith("No import with id");
			return null;
		});
		Counted<PageResponse<ImportBatchListItem>> all = counter.count(() ->
				reads.list(new ImportQueries.Filter(null, null, null), PageRequest.of(0, 100)));
		Counted<PageResponse<ImportBatchListItem>> page = counter.count(() ->
				reads.list(new ImportQueries.Filter(null, null, null), PageRequest.of(0, 1)));
		Counted<DocumentItem> document = counter.count(() -> documents.get(second.document().id()));

		assertThat(detail.statements()).isEqualTo(3);
		assertThat(unknown.statements()).isEqualTo(1);
		assertThat(all.result().items()).extracting(ImportBatchListItem::id).contains(first.id(), second.id());
		assertThat(all.statements()).isEqualTo(1);
		assertThat(page.statements()).isEqualTo(2);
		assertThat(document.statements()).isEqualTo(1);
		assertThat(all.result().totalItems()).isEqualTo(jdbc.queryForObject("select count(*) from import_batch", Long.class));
	}

	// ---------------- database safety nets ----------------

	@Test
	void databaseRefusesChangingADocument() {
		UUID id = upload("immutable").id();
		assertThatThrownBy(() -> owner.update("update source_document set file_name = 'x' where id = ?", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is immutable");
	}

	@Test
	void databaseRefusesTheMakerDecidingTheirOwnBatch() {
		UUID id = create(upload("maker").id(), item("Regulation 11(4)", "x")).id();
		assertThatThrownBy(() -> owner.update(
				"update import_batch set status = 'confirmed', reviewer_id = ?, reviewed_at = now() where id = ?", reviewerA, id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("import_batch");
	}

	@Test
	void databaseRefusesChangingAnItem() {
		UUID id = create(upload("item").id(), item("Regulation 11(4)", "x")).id();
		assertThatThrownBy(() -> owner.update("update import_item set verbatim_text = 'y' where batch_id = ?", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("fixed after insert");
	}

	// ---------------- the SQL regexes of V7 (CLAUDE.md: every regex gets a test) ----------------

	@Test
	void storedSectionAndItsGeneratedKeyMatchTheJavaNormalization() {
		UUID id = create(upload("section key").id(), item(" Regulation \t 11(4)\n", "[FICTITIOUS] x")).id();

		Map<String, Object> stored = jdbc.queryForMap("select section, section_key from import_item where batch_id = ?", id);

		assertThat(stored).containsEntry("section", "Regulation 11(4)")
				.containsEntry("section_key", Sections.key(" Regulation \t 11(4)\n"));
	}

	@Test
	void databaseRefusesASourceUrlThatIsNotHttp() {
		assertThatThrownBy(() -> insertDocument("ftp://regulator.example.invalid/a", null))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("source_document_source_url_check");
	}

	@Test
	void hashFormatRegexAcceptsOnlyLowerCaseHexAndTheDatabaseRefusesOtherHashes() {
		// V7's format CHECK (sha256 ~ '^[0-9a-f]{64}$'): matching and non-matching examples
		String regex = "^[0-9a-f]{64}$";
		assertThat(jdbc.queryForObject("select ? ~ ?", Boolean.class, "0123456789abcdef".repeat(4), regex)).isTrue();
		for (String bad : List.of("A".repeat(64), "a".repeat(63), "a".repeat(65), "g".repeat(64), " " + "a".repeat(64))) {
			assertThat(jdbc.queryForObject("select ? ~ ?", Boolean.class, bad, regex)).as(bad).isFalse();
		}
		// a wrong hash is refused; the hash-equals-content CHECK fires first, the format CHECK is a second net
		assertThatThrownBy(() -> insertDocument(URL, "A".repeat(64)))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("source_document_hash");
	}

	/** Direct SQL insert of a synthetic document (to test the database's own rules); sha256 null = the real hash. */
	private void insertDocument(String sourceUrl, String sha256) {
		byte[] bytes = text("direct");
		jdbc.update("""
				insert into source_document (sha256, content, size_bytes, content_type, source_url, retrieved_at, uploaded_by, is_synthetic)
				values (?, ?, ?, 'text/plain', ?, now(), ?, true)""",
				sha256 != null ? sha256 : DocumentService.sha256(bytes), bytes, bytes.length, sourceUrl, reviewerA);
	}

	// ---------------- helpers ----------------

	private ImportBatchDetail create(UUID document, CreateImportRequest.Item item) {
		return imports.create(reviewerA, new CreateImportRequest(document, regulation, null, List.of(item), null));
	}

	private static CreateImportRequest.Item item(String section, String text) {
		return new CreateImportRequest.Item(section, text, null, null, null);
	}

	/**
	 * Confirms as a checker would: these tests' documents are random text, so the verbatim check finds none of the
	 * items, and the checker signs each of them off (ImportVerbatimDatabaseTest covers the check itself).
	 */
	private ImportBatchDetail confirmSigningOff(UUID batchId, UUID checker, String comment) {
		List<ImportService.SignOff> signOffs = reads.get(batchId).items().stream()
				.filter(item -> item.verbatim() != null && item.verbatim().status() != VerbatimCheck.Status.found)
				.map(item -> new ImportService.SignOff(item.id(), "Compared with the document in the test."))
				.toList();
		return imports.confirm(batchId, checker, comment, signOffs);
	}

	private DocumentItem upload(String label) {
		return documents.upload(reviewerA, new DocumentService.Upload(text(label), label + ".txt", URL, null));
	}

	/** A synthetic text document unique to this call. */
	private static byte[] text(String label) {
		return ("[FICTITIOUS TEXT FOR TESTING] " + label + " " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
	}

	private Map<String, Object> current(String section) {
		return jdbc.queryForMap("select id, verbatim_text from requirement where regulation_id = ? and section = ? and is_current",
				regulation, section);
	}

	/** Own test data (rolled back): an approved mapping of a requirement to a synthetic artifact. */
	private UUID approvedMapping(Map<String, Object> requirement, String artifactCode) {
		jdbc.queryForObject("select set_config('app.user_id', ?, true)", String.class, reviewerB.toString());
		return jdbc.queryForObject("""
				insert into mapping (requirement_id, artifact_id, status, origin, created_by, reviewer_id, reviewed_at, is_synthetic)
				select ?, a.id, 'approved', 'manual', ?, ?, now(), true from artifact a
				where a.artifact_code = ? order by a.version desc limit 1
				returning id""", UUID.class, requirement.get("id"), reviewerA, reviewerB, artifactCode);
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
